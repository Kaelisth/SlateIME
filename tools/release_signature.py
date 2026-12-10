#!/usr/bin/env python3
"""Transfer a verified APK v2 signing block between byte-identical ZIP payloads."""

import argparse
import base64
import hashlib
import json
import re
import struct
import sys
from dataclasses import dataclass
from pathlib import Path

MAGIC = b"APK Sig Block 42"
V2, VERITY_PADDING = 0x7109871A, 0x42726577
MAX_BLOCK = 64 * 1024
FIELDS = {"tag", "original_sha256", "signed_sha256", "padding", "v2_block"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def check_block(block):
    require(32 <= len(block) <= MAX_BLOCK and block.endswith(MAGIC), "invalid APK signing block")
    size = len(block) - 8
    require(struct.unpack_from("<Q", block)[0] == size and
            struct.unpack_from("<Q", block, len(block) - 24)[0] == size, "inconsistent block sizes")
    pos, end, seen = 8, len(block) - 24, set()
    while pos < end:
        require(end - pos >= 12, "truncated signing pair")
        length, kind = struct.unpack_from("<QI", block, pos)
        require(4 <= length <= end - pos - 8 and kind in (V2, VERITY_PADDING) and kind not in seen,
                "unsupported or repeated signing pair")
        value = block[pos + 12:pos + 8 + length]
        if kind == V2:
            require(len(value) >= 4 and struct.unpack_from("<I", value)[0] == len(value) - 4
                    and len(value) > 4, "invalid v2 signer list")
        else:
            require(not any(value), "nonzero verity padding")
        seen.add(kind)
        pos += 8 + length
    require(V2 in seen, "missing v2 signer")


@dataclass(frozen=True)
class Layout:
    start: int
    directory: int
    eocd: int


def layout(data):
    # Release APKs are single-disk ZIP32 files without a ZIP comment.
    end = len(data) - 22
    require(end >= 0, "truncated ZIP")
    sig, disk, cd_disk, count, total, length, cd, comment = struct.unpack_from("<4s4H2IH", data, end)
    require(sig == b"PK\x05\x06" and disk == cd_disk == comment == 0 and 0 < count == total < 65535
            and cd + length == end and cd >= 32, "unsupported ZIP end record")
    start = cd - 8 - struct.unpack_from("<Q", data, cd - 24)[0]
    require(0 <= start <= cd - 32 and cd - start <= MAX_BLOCK, "invalid signing block offset")
    check_block(data[start:cd])
    pos = cd
    for _ in range(count):
        require(pos + 46 <= end and data[pos:pos + 4] == b"PK\x01\x02", "invalid central directory")
        name, extra, note, file_disk = struct.unpack_from("<4H", data, pos + 28)
        local = struct.unpack_from("<I", data, pos + 42)[0]
        require(file_disk == 0 and local + 30 <= start and data[local:local + 4] == b"PK\x03\x04",
                "invalid local ZIP header")
        pos += 46 + name + extra + note
    require(pos == end, "unexpected central-directory trailer")
    return Layout(start, cd, end)


def rebuild(original, old, block, padding):
    # Build Tools 35 may align the new signing block to 4 KiB without moving any ZIP entry.
    require(type(padding) is int and padding in (0, -old.start % 4096), "unexpected alignment padding")
    directory = old.start + padding + len(block)
    require(directory < 0xFFFFFFFF, "ZIP64 is unsupported")
    return (original[:old.start] + bytes(padding) + block + original[old.directory:old.eocd + 16]
            + struct.pack("<I", directory) + original[old.eocd + 20:])


def check_tag(tag):
    require(isinstance(tag, str) and re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag), "invalid version tag")


def extract(args):
    check_tag(args.tag)
    original, signed = args.original.read_bytes(), args.signed.read_bytes()
    old, new = layout(original), layout(signed)
    block = signed[new.start:new.directory]
    padding = new.start - old.start
    require(rebuild(original, old, block, padding) == signed,
            "ZIP payload changed; sign the original with --alignment-preserved true and v2 only")
    receipt = {"tag": args.tag, "original_sha256": digest(original), "signed_sha256": digest(signed),
               "padding": padding, "v2_block": base64.b64encode(block).decode("ascii")}
    return (json.dumps(receipt, indent=2) + "\n").encode("utf-8")


def apply(args):
    require(args.receipt.stat().st_size <= 2 * MAX_BLOCK, "receipt too large")
    receipt = json.loads(args.receipt.read_text(encoding="utf-8"))
    require(isinstance(receipt, dict) and set(receipt) == FIELDS, "unexpected receipt fields")
    check_tag(receipt["tag"])
    if args.tag is not None:
        require(receipt["tag"] == args.tag, "receipt tag mismatch")
    for field in ("original_sha256", "signed_sha256"):
        require(isinstance(receipt[field], str) and re.fullmatch(r"[0-9a-f]{64}", receipt[field]),
                "invalid SHA-256")
    original = args.original.read_bytes()
    require(digest(original) == receipt["original_sha256"], "original APK checksum mismatch")
    require(isinstance(receipt["v2_block"], str), "invalid encoded block")
    block = base64.b64decode(receipt["v2_block"], validate=True)
    check_block(block)
    result = rebuild(original, layout(original), block, receipt["padding"])
    require(digest(result) == receipt["signed_sha256"], "signed APK checksum mismatch")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    for command in ("extract", "apply"):
        sub = commands.add_parser(command)
        sub.add_argument("original", type=Path)
        sub.add_argument("signed" if command == "extract" else "receipt", type=Path)
        sub.add_argument("output", type=Path, help="new file to create")
        sub.add_argument("--tag", required=command == "extract", help="release tag such as v0.2.0")
    args = parser.parse_args()
    try:
        result = extract(args) if args.command == "extract" else apply(args)
        with args.output.open("xb") as output:
            output.write(result)
    except (OSError, ValueError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
