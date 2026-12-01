"""Merge classes.dex (and any extra files) into an aapt2-produced APK.

Preserves each entry's original compression method, which matters because
resources.arsc must stay uncompressed for targetSdk >= 30.
"""
import os
import sys
import zipfile

if len(sys.argv) < 4:
    print("usage: merge.py <base.apk> <out.apk> <extra-file> [extra-file ...]")
    sys.exit(2)

base, out = sys.argv[1], sys.argv[2]
extras = sys.argv[3:]

with zipfile.ZipFile(base) as zin:
    with zipfile.ZipFile(out, "w") as zout:
        for item in zin.infolist():
            data = zin.read(item.filename)
            zi = zipfile.ZipInfo(item.filename, date_time=item.date_time)
            zi.compress_type = item.compress_type
            zi.external_attr = item.external_attr
            zi.create_system = 0
            zout.writestr(zi, data)

        for extra in extras:
            name = os.path.basename(extra)
            with open(extra, "rb") as fh:
                data = fh.read()
            zi = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_STORED
            zi.external_attr = 0o644 << 16
            zi.create_system = 0
            zout.writestr(zi, data)

print("merged -> %s (%d bytes)" % (out, os.path.getsize(out)))
