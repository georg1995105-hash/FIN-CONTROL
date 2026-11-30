import io
import struct
import unittest
import zipfile
from verify_phantom_control_release import verify_native_libraries


def library(wide,machine,alignment=16384):
    data=bytearray(128);data[:7]=b'\x7fELF'+bytes([2 if wide else 1,1,1])
    struct.pack_into('<HHI',data,16,3,machine,1)
    struct.pack_into('<Q' if wide else '<I',data,32 if wide else 28,64)
    struct.pack_into('<HHH',data,52 if wide else 40,64 if wide else 52,56 if wide else 32,1)
    row=(1,5,0,0,0,128,128,alignment) if wide else (1,0,0,0,128,128,5,alignment)
    struct.pack_into('<IIQQQQQQ' if wide else '<IIIIIIII',data,64,*row)
    return bytes(data)


def apk(replacements=None):
    entries={name:library(wide,machine) for name,wide,machine in (
        ('arm64-v8a',True,183),('armeabi-v7a',False,40),('x86',False,3),('x86_64',True,62))}
    entries.update(replacements or {})
    out=io.BytesIO()
    with zipfile.ZipFile(out,'w') as archive:
        for abi,data in entries.items():
            if data is not None:archive.writestr('lib/'+abi+'/libfixture.so',data)
    out.seek(0);return out


class NativeAlignmentTest(unittest.TestCase):
    def test_all_abis_and_valid_legacy_32bit_alignment(self):
        report=verify_native_libraries(apk({'x86':library(False,3,4096)}))
        self.assertEqual(len(report),4)
        self.assertEqual(sum(row['requires16KiB'] for row in report),2)
        self.assertEqual(next(row for row in report if '/x86/' in row['entry'])['loadAlignments'],[4096])

    def test_64bit_four_kib_wrong_arch_truncated_and_inconsistent_load_rejected(self):
        malformed=bytearray(library(True,183));struct.pack_into('<Q',malformed,64+16,1)
        for bad in (library(True,183,4096),library(True,62),library(True,183)[:80],bytes(malformed),b'not an ELF'):
            with self.subTest(data=bad[:12]),self.assertRaises(ValueError):
                verify_native_libraries(apk({'arm64-v8a':bad}))
        with self.assertRaises(ValueError):verify_native_libraries(apk({'x86':None}))
