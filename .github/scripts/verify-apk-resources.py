import struct
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1]) as apk:
    entry = apk.getinfo("resources.arsc")
    if entry.compress_type != zipfile.ZIP_STORED:
        raise SystemExit("resources.arsc must be uncompressed")
    with open(sys.argv[1], "rb") as file:
        file.seek(entry.header_offset)
        header = file.read(30)
        if len(header) != 30 or header[:4] != b"PK\x03\x04":
            raise SystemExit("Invalid resources.arsc local header")
        name_length, extra_length = struct.unpack_from("<HH", header, 26)
        offset = entry.header_offset + 30 + name_length + extra_length
        if offset % 4:
            raise SystemExit("resources.arsc is not 4-byte aligned")
