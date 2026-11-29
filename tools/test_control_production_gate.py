import copy
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from control_production_gate import selection,authorized_run,artifact_metadata,REPOSITORY,WORKFLOW,BRANCH,CERTIFICATE,JOBS

class ProductionGateTest(unittest.TestCase):
    def fixtures(self):
        expected=selection({'PC_ACCEPT_RUN':'123','PC_ACCEPT_SOURCE':'a'*40,'PC_ACCEPT_DIGEST':'b'*64,'PC_ACCEPT_CODE':'37','PC_ACCEPT_NAME':'1.1.7'})
        run={'id':123,'head_sha':'a'*40,'path':WORKFLOW,'head_branch':BRANCH,'repository':{'full_name':REPOSITORY},
             'head_repository':{'full_name':REPOSITORY},'event':'push','status':'completed','conclusion':'success'}
        jobs={'total_count':4,'jobs':[{'name':n,'status':'completed','conclusion':'success'} for n in JOBS]}
        return expected,run,jobs
    def test_rejects_wrong_workflow_fork_sha_branch_and_incomplete_upgrade(self):
        expected,run,jobs=self.fixtures();authorized_run(run,jobs,expected)
        for patch in [{'head_sha':'c'*40},{'head_branch':'main'},{'path':'.github/workflows/unsigned.yml'},
                      {'conclusion':'failure'},{'event':'pull_request'},{'head_repository':{'full_name':'other/fork'}}]:
            with self.subTest(patch=patch),self.assertRaises(ValueError):authorized_run({**run,**patch},jobs,expected)
        for state in ('failure','skipped','cancelled',''):
            changed=copy.deepcopy(jobs);changed['jobs'][-1]['conclusion']=state
            with self.assertRaises(ValueError):authorized_run(run,changed,expected)
        with self.assertRaises(ValueError):authorized_run(run,{'total_count':4,'jobs':jobs['jobs'][:3]},expected)
    def test_untrusted_input_is_data_not_shell(self):
        for key in ('RUN','SOURCE','DIGEST','CODE','NAME'):
            env={'PC_ACCEPT_RUN':'123','PC_ACCEPT_SOURCE':'a'*40,'PC_ACCEPT_DIGEST':'b'*64,'PC_ACCEPT_CODE':'37','PC_ACCEPT_NAME':'1.1.7'}
            env['PC_ACCEPT_'+key]='$(not-a-command)'
            with self.assertRaises(ValueError):selection(env)
    def test_local_artifact_binding_rejects_source_and_byte_substitution(self):
        expected,_,_=self.fixtures()
        with tempfile.TemporaryDirectory() as name:
            directory=Path(name);raw=b'SYNTHETIC APK BYTES ONLY'
            expected['digest']=hashlib.sha256(raw).hexdigest()
            (directory/'phantom-control.apk').write_bytes(raw)
            (directory/'source-sha.txt').write_text(expected['source'])
            record={'packageName':'pro.veor.phantomcontrol','apkSha256':expected['digest'],'certificateSha256':CERTIFICATE,'versionCode':37,'versionName':'1.1.7'}
            (directory/'verification.json').write_text(json.dumps(record));self.assertEqual(artifact_metadata(directory,expected),record)
            for patch in [{'versionCode':36},{'versionName':'old'},{'certificateSha256':'c'*64}]:
                (directory/'verification.json').write_text(json.dumps({**record,**patch}))
                with self.assertRaises(ValueError):artifact_metadata(directory,expected)
            (directory/'verification.json').write_text(json.dumps(record))
            (directory/'source-sha.txt').write_text('c'*40)
            with self.assertRaises(ValueError):artifact_metadata(directory,expected)
            (directory/'source-sha.txt').write_text(expected['source']);(directory/'phantom-control.apk').write_bytes(b'SUBSTITUTED')
            with self.assertRaises(ValueError):artifact_metadata(directory,expected)
