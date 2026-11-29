"""Fail-closed selection of an adjacent, officially signed PHANTOM CONTROL APK.

Only successful runs from the existing signing workflow and branch are eligible.
Verifies signed bytes with the official Android Build Tools before installation.
"""
import argparse
import hashlib
import json
import pathlib
import re
import shutil
import subprocess
import tempfile

PACKAGE='pro.veor.phantomcontrol'
HEX=re.compile(r'[0-9a-f]{64}\Z')
MAX_APK_BYTES=96*1024*1024

def valid_previous(current,previous):
    if not isinstance(current,dict) or not isinstance(previous,dict):return False
    try:
        codes=(current['versionCode'],previous['versionCode'])
        if any(type(code) is not int or code<1 for code in codes) or codes[1]+1!=codes[0]:return False
        if any(r.get('packageName')!=PACKAGE for r in (current,previous)):return False
        if any(not isinstance(r.get('versionName'),str) or not 1<=len(r['versionName'])<=40 for r in (current,previous)):return False
        for key in ('certificateSha256','apkSha256'):
            if any(not isinstance(r.get(key),str) or not HEX.fullmatch(r[key]) for r in (current,previous)):return False
        return (current['certificateSha256']==previous['certificateSha256'] and
                current['apkSha256']!=previous['apkSha256'] and
                current['versionName']!=previous['versionName'])
    except (KeyError,TypeError):return False

def verify_content(directory,metadata,source_sha):
    if not isinstance(metadata,dict) or not HEX.fullmatch(str(metadata.get('apkSha256',''))):return False
    if not re.fullmatch(r'[0-9a-f]{40}',source_sha):return False
    apk=directory/'phantom-control.apk'
    files=(apk,directory/'verification.json',directory/'source-sha.txt')
    if any(not p.is_file() or p.is_symlink() for p in files):return False
    if not 0<apk.stat().st_size<=MAX_APK_BYTES:return False
    with apk.open('rb') as stream:
        digest=hashlib.file_digest(stream,'sha256').hexdigest()
    return digest==metadata['apkSha256'] and files[2].read_text().strip()==source_sha

def checked(command,timeout=60):
    return subprocess.run(command,check=True,capture_output=True,text=True,timeout=timeout).stdout

def select(current_directory,previous_directory,repository,branch,run_id,build_tools):
    if not re.fullmatch(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+',repository):raise ValueError('Invalid repository')
    if branch!='work/phantom-control-20261128' or not run_id.isdecimal():raise ValueError('Unexpected workflow')
    if not (build_tools/'apksigner').is_file():raise ValueError('Missing signing verifier')
    current=json.loads((current_directory/'verification.json').read_text())
    source=(current_directory/'source-sha.txt').read_text().strip()
    if not verify_content(current_directory,current,source):raise ValueError('Current candidate integrity failure')
    endpoint=('repos/'+repository+'/actions/workflows/phantom-control-signed-candidate.yml/runs'
              '?branch='+branch.replace('/','%2F')+'&status=success&per_page=30')
    runs=json.loads(checked(['gh','api',endpoint],30)).get('workflow_runs')
    if not isinstance(runs,list):raise ValueError('Invalid signing workflow history')
    for run in runs[:30]:
        if (not isinstance(run,dict) or run.get('conclusion')!='success' or run.get('head_branch')!=branch
                or type(run.get('id')) is not int or str(run['id'])==run_id
                or not re.fullmatch(r'[0-9a-f]{40}',str(run.get('head_sha','')))):continue
        with tempfile.TemporaryDirectory(prefix='control-previous-') as name:
            folder=pathlib.Path(name)
            try:
                checked(['gh','run','download',str(run['id']),'--repo',repository,
                         '--name','phantom-control-signed-candidate','--dir',str(folder)],70)
                prior=json.loads((folder/'verification.json').read_text())
            except (OSError,ValueError,subprocess.SubprocessError):continue
            if not valid_previous(current,prior):continue
            if not verify_content(folder,prior,run['head_sha']):
                raise ValueError('Adjacent candidate digest/source mismatch')
            verifier=pathlib.Path(__file__).with_name('verify_phantom_control_release.py')
            try:
                checked(['python3','-B',str(verifier),str(folder/'phantom-control.apk'),
                         '--build-tools',str(build_tools),'--expected-sha256',prior['apkSha256'],
                         '--certificate-sha256',prior['certificateSha256'],
                         '--version-code',str(prior['versionCode']),
                         '--version-name',prior['versionName']],75)
            except (OSError,subprocess.SubprocessError) as exc:
                raise ValueError('Adjacent APK signature verification failed') from exc
            previous_directory.mkdir(parents=True,exist_ok=False)
            for item in ('phantom-control.apk','verification.json','source-sha.txt'):
                shutil.copyfile(folder/item,previous_directory/item)
            print('ADJACENT_SIGNED_CANDIDATES_VERIFIED')
            print('PREVIOUS_SIGNED_RUN='+str(run['id']))
            return
    raise ValueError('Missing verified adjacent signed release, refusing test')

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('current',type=pathlib.Path)
    parser.add_argument('previous',type=pathlib.Path)
    parser.add_argument('--repo',required=True)
    parser.add_argument('--branch',required=True)
    parser.add_argument('--run',required=True)
    parser.add_argument('--build-tools',type=pathlib.Path,required=True)
    args=parser.parse_args()
    try:select(args.current,args.previous,args.repo,args.branch,args.run,args.build_tools)
    except (OSError,ValueError,subprocess.SubprocessError):
        parser.exit(1,'SIGNED_UPGRADE_GATE_FAILED\n')
