import struct
import sys
from zipfile import ZipFile, ZipInfo, ZIP_STORED

with ZipFile(sys.argv[1]) as source, ZipFile(sys.argv[3], "w") as output:
    for name in source.namelist() + ["classes.dex"]:
        item = ZipInfo(name)
        item.compress_type = ZIP_STORED if name in ("resources.arsc", "classes.dex") else source.getinfo(name).compress_type
        if item.compress_type == ZIP_STORED:
            padding = -(output.fp.tell() + 30 + len(name.encode()) + 4) % 4
            item.extra = struct.pack("<HH", 0xd935, padding) + bytes(padding)
        if name == "classes.dex":
            with open(sys.argv[2], "rb") as dex:
                output.writestr(item, dex.read())
        else:
            output.writestr(item, source.read(name))
