"""Verify a PHANTOM CONTROL APK against the trusted release record."""

import argparse
import hashlib
import json
import pathlib
import re
import subprocess
import struct
import zipfile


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


def verify_native_libraries(apk):
    """Check actual ELF load segments; ZIP alignment alone cannot prove this.

    Android16KiB devices use64-bit ABIs. Preserve valid4KiB32-bit libraries,
    while recording their actual segment alignment too. Nothing is extracted.
    """
    machines={'arm64-v8a':(2,183),'armeabi-v7a':(1,40),'x86':(1,3),'x86_64':(2,62)}
    report=[];seen=set();total=0
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.infolist():
            if not entry.filename.startswith('lib/') or not entry.filename.endswith('.so'):continue
            parts=entry.filename.split('/')
            if (len(parts)!=3 or parts[1] not in machines or
                    not re.fullmatch(r'[A-Za-z0-9_.+-]+[.]so',parts[2]) or
                    entry.filename in seen or not 0<entry.file_size<=16*1024*1024):
                raise ValueError('Untrusted native APK entry')
            seen.add(entry.filename);total+=entry.file_size
            if total>64*1024*1024:raise ValueError('Native APK entries exceed verification budget')
            data=archive.read(entry)
            elf_class,machine=machines[parts[1]];wide=elf_class==2
            if (len(data)<(64 if wide else 52) or data[:4]!=b'\x7fELF' or
                    data[4]!=elf_class or data[5:7]!=b'\x01\x01' or
                    struct.unpack_from('<HHI',data,16)!=(3,machine,1) or
                    struct.unpack_from('<H',data,52 if wide else 40)[0]!=(64 if wide else 52)):
                raise ValueError('Native ELF identity differs from its ABI')
            offset=struct.unpack_from('<Q' if wide else '<I',data,32 if wide else 28)[0]
            size,count=struct.unpack_from('<HH',data,54 if wide else 42)
            expected_size=56 if wide else 32
            if size!=expected_size or not 1<=count<=4096 or offset<(64 if wide else 52) or offset+size*count>len(data):
                raise ValueError('Invalid native ELF program headers')
            alignments=[]
            for index in range(count):
                row=struct.unpack_from('<IIQQQQQQ' if wide else '<IIIIIIII',data,offset+index*size)
                if row[0]!=1:continue
                start,address,files,memory=(row[2],row[3],row[5],row[6]) if wide else (row[1],row[2],row[4],row[5])
                alignment=row[-1]
                if (alignment<(16384 if wide else 4096) or alignment&(alignment-1) or
                        start%alignment!=address%alignment or files>memory or start+files>len(data) or
                        address+memory>1<<(64 if wide else 32)):
                    raise ValueError('Native ELF load segment is not page compatible')
                alignments.append(alignment)
            if not alignments:raise ValueError('Native ELF has no load segments')
            report.append({'entry':entry.filename,'elfBits':64 if wide else 32,
                           'loadAlignments':alignments,'requires16KiB':wide})
    if {row['entry'].split('/')[1] for row in report}!=NATIVE_ABIS:
        raise ValueError('Actual native library ABI set differs from the universal APK contract')
    return report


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
    verify_native_libraries(apk)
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
    except (OSError, ValueError, zipfile.BadZipFile, subprocess.TimeoutExpired) as error:
        parser.exit(1, f'{error}\n')
