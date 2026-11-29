import hashlib
import json
import pathlib
import tempfile
import unittest
from select_phantom_control_previous import valid_previous,verify_content

def candidate(code):
    return {'versionCode':code,'versionName':f'0.1.0-alpha{code}',
            'packageName':'pro.veor.phantomcontrol','apkSha256':f'{code%10}'*64,
            'certificateSha256':'a'*64}

class AdjacentSignedTest(unittest.TestCase):
    def test_only_adjacent_versions(self):
        self.assertTrue(valid_previous(candidate(14),candidate(13)))
        for prior in (12,14,15):
            self.assertFalse(valid_previous(candidate(14),candidate(prior)))
    def test_signing_identity_and_hashes(self):
        prior=candidate(13)
        for key,value in [('certificateSha256','b'*64),('packageName','wrong'),
                          ('apkSha256','z'*64),('versionCode',True),('versionName','')]:
            with self.subTest(key=key):
                self.assertFalse(valid_previous(candidate(14),{**prior,key:value}))
    def test_bad_metadata(self):
        for bad in (None,[],{},'string'):
            self.assertFalse(valid_previous(candidate(14),bad))
    def test_digest_source_and_symlink(self):
        with tempfile.TemporaryDirectory() as name:
            folder=pathlib.Path(name)
            apk=folder/'phantom-control.apk'
            apk.write_bytes(b'fake apk')
            metadata=candidate(13)
            metadata['apkSha256']=hashlib.sha256(apk.read_bytes()).hexdigest()
            (folder/'verification.json').write_text(json.dumps(metadata))
            (folder/'source-sha.txt').write_text('b'*40)
            self.assertTrue(verify_content(folder,metadata,'b'*40))
            self.assertFalse(verify_content(folder,metadata,'c'*40))
            apk.write_bytes(b'altered')
            self.assertFalse(verify_content(folder,metadata,'b'*40))
            apk.unlink()
            (folder/'source.apk').write_bytes(b'fake apk')
            apk.symlink_to(folder/'source.apk')
            self.assertFalse(verify_content(folder,metadata,'b'*40))

if __name__=='__main__':unittest.main()
