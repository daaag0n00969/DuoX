#!/usr/bin/env python3
"""Verify the exact public OAuth Client ID compiled in a release APK's DEX."""
import pathlib
import re
import struct
import sys
import zipfile

BUILD_CONFIG = "Lio/duox/filemanager/BuildConfig;"
FIELD = "YANDEX_OAUTH_CLIENT_ID"


def uleb(data, pos):
    value = 0
    for shift in range(0, 35, 7):
        byte = data[pos]
        pos += 1
        value |= (byte & 127) << shift
        if byte < 128:
            return value, pos
    raise ValueError("Invalid DEX ULEB128")


def uint(data, pos):
    return struct.unpack_from("<I", data, pos)[0]


def client_ids(data):
    if not data.startswith(b"dex\n"):
        raise ValueError("Invalid DEX header")
    string_count, string_off = struct.unpack_from("<II", data, 56)
    type_count, type_off = struct.unpack_from("<II", data, 64)
    field_count, field_off = struct.unpack_from("<II", data, 80)
    class_count, class_off = struct.unpack_from("<II", data, 96)

    def string(index):
        if not 0 <= index < string_count:
            raise ValueError("Invalid DEX string index")
        offset = uint(data, string_off + 4 * index)
        _, offset = uleb(data, offset)
        # Expected descriptor, field name and public Client ID are ASCII.
        return data[offset:data.index(0, offset)].decode("utf-8", errors="replace")

    for i in range(class_count):
        pos = class_off + 32 * i
        type_index = uint(data, pos)
        if not 0 <= type_index < type_count:
            raise ValueError("Invalid DEX type index")
        if string(uint(data, type_off + 4 * type_index)) != BUILD_CONFIG:
            continue
        class_data, values = uint(data, pos + 24), uint(data, pos + 28)
        if not class_data or not values:
            raise ValueError("BuildConfig has no static values")
        static_count, class_data = uleb(data, class_data)
        for _ in range(3):
            _, class_data = uleb(data, class_data)
        value_count, values = uleb(data, values)
        if value_count > static_count:
            raise ValueError("Invalid DEX static values count")
        field_index = 0
        for j in range(static_count):
            delta, class_data = uleb(data, class_data)
            field_index += delta
            _, class_data = uleb(data, class_data)
            if not 0 <= field_index < field_count:
                raise ValueError("Invalid DEX field index")
            field = string(uint(data, field_off + 8 * field_index + 4))
            if j >= value_count:
                if field == FIELD:
                    raise ValueError("Yandex Client ID has no encoded value")
                continue
            header = data[values]
            values += 1
            kind, length = header & 31, (header >> 5) + 1
            if kind in (0x1E, 0x1F):  # null, boolean
                decoded = None
            elif kind in (0, 2, 3, 4, 6, 0x10, 0x11, 0x17):  # primitives and strings
                if values + length > len(data):
                    raise ValueError("Invalid DEX value")
                decoded = int.from_bytes(data[values:values + length], "little")
                values += length
            else:
                raise ValueError("Unsupported BuildConfig static value")
            if field == FIELD:
                if kind != 0x17:
                    raise ValueError("Yandex Client ID is not a DEX string")
                yield string(decoded)


def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: check_release_yandex_id.py APK public-id-file")
    expected = pathlib.Path(sys.argv[2]).read_text(encoding="utf-8").strip()
    if not re.fullmatch(r"[a-f0-9]{32}", expected):
        raise SystemExit("Invalid registered DuoX public Client ID")
    with zipfile.ZipFile(sys.argv[1]) as apk:
        ids = [
            value
            for name in apk.namelist()
            if re.fullmatch(r"classes(?:[0-9]+)?\.dex", name)
            for value in client_ids(apk.read(name))
        ]
    if ids != [expected]:
        raise SystemExit("Release rejected: compiled DuoX Yandex Client ID mismatch or absent")
    print("Verified compiled public DuoX Yandex Client ID")


if __name__ == "__main__":
    main()
