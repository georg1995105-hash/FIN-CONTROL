"""Select an existing signed candidate; no build, enrollment or production write."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
from select_phantom_control_previous import verify_content

REPOSITORY='georg1995105-hash/FIN-CONTROL'
BRANCH='work/phantom-control-20261128'
WORKFLOW='.github/workflows/phantom-control-signed-candidate.yml'
CERTIFICATE='95492ab0b868d7e32547506caca265723613d61404262a7ba1670ad9615179d9'
JOBS={'build','sign','Signed Android 15 phone','Signed Android 15 tablet'}


def selection(environment):
    value={key:environment.get('PC_ACCEPT_'+key.upper(),'') for key in ('run','source','digest','code','name')}
    if (not re.fullmatch('[1-9][0-9]{0,18}',value['run']) or
        not re.fullmatch('[a-f0-9]{40}',value['source']) or not re.fullmatch('[a-f0-9]{64}',value['digest']) or
        not re.fullmatch('[1-9][0-9]{0,9}',value['code']) or int(value['code'])>2147483647 or
        not re.fullmatch('[A-Za-z0-9][A-Za-z0-9._+-]{0,39}',value['name'])):
        raise ValueError('Explicit bounded artifact selection required')
    return value


def authorized_run(run,jobs,expected):
    if (not isinstance(run,dict) or not isinstance(jobs,dict) or
        run.get('id')!=int(expected['run']) or run.get('head_sha')!=expected['source'] or
        run.get('path')!=WORKFLOW or run.get('head_branch')!=BRANCH or
        run.get('repository',{}).get('full_name')!=REPOSITORY or
        run.get('head_repository',{}).get('full_name')!=REPOSITORY or
        run.get('event') not in ('push','workflow_dispatch') or
        run.get('status')!='completed' or run.get('conclusion')!='success'):
        raise ValueError('Exact successful existing signing workflow required')
    records=jobs.get('jobs')
    if (jobs.get('total_count')!=4 or not isinstance(records,list) or len(records)!=4 or
        any(not isinstance(job,dict) for job in records) or
        {job.get('name') for job in records}!=JOBS or
        any(job.get('status')!='completed' or job.get('conclusion')!='success' for job in records)):
        raise ValueError('Every build, signature and adjacent-upgrade job must pass')


def artifact_metadata(directory,expected):
    record=json.loads((directory/'verification.json').read_text())
    if (record.get('packageName')!='pro.veor.phantomcontrol' or record.get('apkSha256')!=expected['digest'] or
        record.get('certificateSha256')!=CERTIFICATE or type(record.get('versionCode')) is not int or
        record['versionCode']!=int(expected['code']) or record.get('versionName')!=expected['name'] or
        not verify_content(directory,record,expected['source'])):
        raise ValueError('Artifact bytes, source, version or signing identity differ')
    return record


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('stage',choices=('run','artifact'));parser.add_argument('--directory',type=Path,default=Path('candidate'))
    parser.add_argument('--build-tools',type=Path)
    args=parser.parse_args();expected=selection(os.environ)
    if args.stage=='run':
        def api(path):return json.loads(subprocess.run(['gh','api','repos/'+REPOSITORY+path],capture_output=True,text=True,check=True,timeout=30).stdout)
        base='/actions/runs/'+expected['run']
        authorized_run(api(base),api(base+'/jobs?per_page=100'),expected)
        print('EXACT_SUCCESSFUL_SIGNING_RUN_AND_ALL_JOBS_VERIFIED')
    else:
        if args.build_tools is None:raise ValueError('Official Android tools required')
        artifact_metadata(args.directory,expected)
        from verify_phantom_control_release import verify
        proof=verify(args.directory/'phantom-control.apk',args.build_tools,expected['digest'],CERTIFICATE,int(expected['code']),expected['name'])
        print(json.dumps(proof,sort_keys=True))


if __name__=='__main__':
    try:main()
    except (OSError,ValueError,TypeError,KeyError,AttributeError,subprocess.SubprocessError):
        raise SystemExit('PRODUCTION_CANDIDATE_GATE_FAILED')
