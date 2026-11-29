"""Build disposable release-signed adjacent APKs for in-app OTA UI acceptance.

All signing keys and the temporary trust anchor remain in RUNNER_TEMP.
The QA manifest overlay exists only in CI; never publish these APKs.
"""
import hashlib
import json
import os
import pathlib
import re
import secrets
import subprocess
import sys

ROOT=pathlib.Path.cwd()
STAGE=pathlib.Path(os.environ['RUNNER_TEMP'])/'phantom-ota-fixture'
TOOLS=pathlib.Path(os.environ['ANDROID_HOME'])/'build-tools'/'35.0.0'
GRADLE=ROOT/'app'/'build.gradle.kts'

def exec_ok(*args, env=None, quiet=False):
    return subprocess.run(list(map(str,args)),check=True,timeout=420,env=env,
                          stdout=subprocess.DEVNULL if quiet else None,
                          stderr=subprocess.DEVNULL if quiet else None)

def stdout(*args):
    return subprocess.run(list(map(str,args)),check=True,timeout=30,
                          capture_output=True,text=True).stdout

def write_overlay():
    raw=ROOT/'app/src/release/res/raw';xml=ROOT/'app/src/release/res/xml'
    raw.mkdir(parents=True,exist_ok=True);xml.mkdir(parents=True,exist_ok=True)
    (raw/'qa_ca.pem').write_bytes((STAGE/'ca.pem').read_bytes())
    (xml/'qa_network_security.xml').write_text(
        '<network-security-config><domain-config cleartextTrafficPermitted="false">'
        '<domain includeSubdomains="false">10.0.2.2</domain><trust-anchors>'
        '<certificates src="@raw/qa_ca"/></trust-anchors>'
        '</domain-config></network-security-config>\n')
    (ROOT/'app/src/release/AndroidManifest.xml').write_text(
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android">'
        '<application android:networkSecurityConfig="@xml/qa_network_security"/>'
        '</manifest>\n')

def build(code,name,env):
    exec_ok('gradle','--no-daemon','--console=plain',':app:clean',':app:assembleRelease')
    unsigned=ROOT/'app/build/outputs/apk/release/app-release-unsigned.apk'
    aligned=STAGE/'aligned.apk';signed=STAGE/('alpha'+str(code)+'.apk')
    exec_ok(TOOLS/'zipalign','-P','16','-f','4',unsigned,aligned)
    exec_ok(TOOLS/'apksigner','sign','--ks',STAGE/'lab.p12',
            '--ks-type','PKCS12','--ks-key-alias','phantom-control-lab',
            '--ks-pass','env:PC_LAB_STORE_PASSWORD','--key-pass','env:PC_LAB_STORE_PASSWORD',
            '--v1-signing-enabled','false','--v2-signing-enabled','true',
            '--v3-signing-enabled','true','--v4-signing-enabled','false',
            '--out',signed,aligned,env=env)
    result=stdout(TOOLS/'apksigner','verify','--verbose','--print-certs',signed)
    schemes=(
        'Verified using v2 scheme (APK Signature Scheme v2): true',
        'Verified using v3 scheme (APK Signature Scheme v3): true',
        'Verified using v3.1 scheme (APK Signature Scheme v3.1): true',
    )
    if not any(scheme in result for scheme in schemes):
        print('Signing checks: ' + repr([line.strip() for line in result.splitlines()
                                         if 'Verified using' in line]),flush=True)
        raise ValueError('Lab signature must verify as v2 or newer')
    cert=re.search(r'^Signer #1 certificate SHA-256 digest: ([0-9a-f]{64})$',result,re.M)
    if not cert:raise ValueError('Missing lab certificate')
    badge=stdout(TOOLS/'aapt','dump','badging',signed)
    if "name='pro.veor.phantomcontrol' versionCode='"+str(code)+"' versionName='"+name+"'" not in badge:
        raise ValueError('Lab package identity changed')
    digest=hashlib.sha256(signed.read_bytes()).hexdigest()
    exec_ok('python3','-B',ROOT/'tools/verify_phantom_control_release.py',signed,
            '--build-tools',TOOLS,'--expected-sha256',digest,
            '--certificate-sha256',cert.group(1),
            '--version-code',str(code),'--version-name',name)
    return cert.group(1),digest

def main():
    os.umask(0o077)
    STAGE.mkdir(mode=0o700,parents=True,exist_ok=True)
    original=GRADLE.read_text()
    if original.count('versionCode = 15')!=1 or original.count('versionName = "0.1.0-alpha15"')!=1:
        raise ValueError('Exact alpha15 source required')
    exec_ok('openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1',
            '-subj','/CN=PHANTOM-OTA-LAB','-addext','basicConstraints=critical,CA:TRUE',
            '-keyout',STAGE/'ca.key','-out',STAGE/'ca.pem',quiet=True)
    exec_ok('openssl','req','-new','-newkey','rsa:2048','-nodes',
            '-subj','/CN=10.0.2.2','-keyout',STAGE/'leaf.key',
            '-out',STAGE/'leaf.csr',quiet=True)
    (STAGE/'leaf.ext').write_text(
        'subjectAltName=IP:10.0.2.2,DNS:localhost\n'
        'basicConstraints=critical,CA:FALSE\nextendedKeyUsage=serverAuth\n')
    exec_ok('openssl','x509','-req','-in',STAGE/'leaf.csr','-CA',STAGE/'ca.pem',
            '-CAkey',STAGE/'ca.key','-CAcreateserial','-days','1',
            '-extfile',STAGE/'leaf.ext','-out',STAGE/'leaf.pem',quiet=True)
    write_overlay()
    password=secrets.token_urlsafe(27)
    exec_ok('keytool','-genkeypair','-alias','phantom-control-lab',
            '-keystore',STAGE/'lab.p12','-storetype','PKCS12',
            '-storepass',password,'-keypass',password,'-keyalg','RSA',
            '-keysize','3072','-validity','1','-dname','CN=PHANTOM-OTA-LAB',quiet=True)
    env={**os.environ,'PC_LAB_STORE_PASSWORD':password}
    try:
        GRADLE.write_text(original.replace('versionCode = 15','versionCode = 14')
                          .replace('versionName = "0.1.0-alpha15"',
                                   'versionName = "0.1.0-alpha14"'))
        cert14,_=build(14,'0.1.0-alpha14',env)
        GRADLE.write_text(original)
        cert15,digest=build(15,'0.1.0-alpha15',env)
    finally:
        GRADLE.write_text(original)
    if cert14!=cert15:raise ValueError('Lab upgrade signer mismatch')
    apk=STAGE/'alpha15.apk'
    manifest={'channel':'candidate','packageName':'pro.veor.phantomcontrol',
              'versionCode':15,'versionName':'0.1.0-alpha15',
              'bytes':apk.stat().st_size,'apkSha256':digest,
              'certificateSha256':cert15,'sourceSha':os.environ['GITHUB_SHA']}
    (STAGE/'manifest.json').write_text(json.dumps(manifest))
    print('ADJACENT_LAB_RELEASE_SIGNING_VERIFIED')

if __name__=='__main__':main()
