"""Verify a PHANTOM CONTROL APK against the trusted release record."""

import argparse
import hashlib
import json
import pathlib
import re
import subprocess


PACKAGE = 'pro.veor.phantomcontrol'
NATIVE_ABIS = {'arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64'}
FIN_CONTROL_CERTIFICATE = '650413702d47bffa382494b86a8ecc500f3f9d47602d3454cba951210b3c1f75'
PHANTOM_VPN_CERTIFICATE = '86bc0b32349dec451d94ed402a1addc1ad3ec6084439cb8dc05aee88e5d8a4ca'


def apk_tool(build_tools, tool, *arguments):
    process = subprocess.run([build_tools / tool, *arguments], capture_output=True,
                             text=True, check=False, timeout=45)
    if process.returncode:
        raise ValueError(f'{tool} rejected the APK')
    return process.stdout


def verify(apk, build_tools, expected_sha256, certificate_sha256, version_code, version_name):
    if certificate_sha256 in (FIN_CONTROL_CERTIFICATE, PHANTOM_VPN_CERTIFICATE):
        raise ValueError('PHANTOM CONTROL requires a separate signing certificate')
    with apk.open('rb') as source:
        digest = hashlib.file_digest(source, 'sha256').hexdigest()
    if digest != expected_sha256:
        raise ValueError('APK digest differs from the release record')

    signed = apk_tool(build_tools, 'apksigner', 'verify', '--verbose', '--print-certs', apk)
    certificates = re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})$', signed, re.M)
    if [value.lower() for value in certificates] != [certificate_sha256]:
        raise ValueError('APK must have exactly the pinned PHANTOM CONTROL signer')
    schemes = {
        'Verified using v2 scheme (APK Signature Scheme v2): true',
        'Verified using v3 scheme (APK Signature Scheme v3): true',
        'Verified using v3.1 scheme (APK Signature Scheme v3.1): true',
    }
    if schemes.isdisjoint(signed.splitlines()):
        raise ValueError('APK signature v2 or newer verification required')

    manifest = apk_tool(build_tools, 'aapt', 'dump', 'badging', apk)
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", manifest, re.M)
    if package is None or package.groups() != (PACKAGE, str(version_code), version_name):
        raise ValueError('APK package or version differs from the release record')
    if 'application-debuggable' in manifest.splitlines():
        raise ValueError('Debuggable APK cannot enter the release channel')
    apk_tool(build_tools, 'zipalign', '-c', '-P', '16', '4', apk)
    native = re.search(r'^native-code: (.+)$', manifest, re.M)
    abis = re.findall(r"'([^']+)'", native[1]) if native else []
    if set(abis) != NATIVE_ABIS or len(abis) != len(NATIVE_ABIS):
        raise ValueError('Universal APK must contain all four supported native ABIs')
    return {'packageName': PACKAGE, 'versionCode': version_code, 'versionName': version_name,
            'apkSha256': digest, 'certificateSha256': certificate_sha256,
            'nativeAbis': abis}


def fingerprint(value):
    if not re.fullmatch(r'[0-9a-fA-F]{64}', value):
        raise argparse.ArgumentTypeError('Expected a SHA-256 fingerprint')
    return value.lower()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=pathlib.Path)
    parser.add_argument('--build-tools', type=pathlib.Path, required=True)
    parser.add_argument('--expected-sha256', type=fingerprint, required=True)
    parser.add_argument('--certificate-sha256', type=fingerprint, required=True)
    parser.add_argument('--version-code', type=int, required=True)
    parser.add_argument('--version-name', required=True)
    args = parser.parse_args()
    try:
        print(json.dumps(verify(**vars(args)), sort_keys=True))
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f'{error}\n')
