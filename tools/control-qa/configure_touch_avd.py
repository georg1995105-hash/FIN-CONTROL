"""Configure the generated phone/tablet AVD before boot, without a hardware keyboard."""
import os
from pathlib import Path

config=Path(os.environ['ANDROID_AVD_HOME'])/'test.avd/config.ini'
if config.is_symlink() or not config.is_file():
    raise ValueError('Expected generated test AVD configuration')
lines=[line for line in config.read_text().splitlines() if not line.strip().startswith('hw.keyboard=')]
config.write_text('\n'.join(lines)+'\nhw.keyboard=no\n')
print('TOUCH_AVD_CONFIGURED: hw.keyboard=no')
