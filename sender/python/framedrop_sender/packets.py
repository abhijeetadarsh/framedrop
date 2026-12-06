import os
import struct
import zlib

import segno

CHUNK_SIZE = 400
MAX_FPS = 30


def prepare_file(path):
    with open(path, "rb") as source:
        raw = source.read()
    fname = os.path.basename(path).encode("utf-8")[:255]
    payload = bytes([len(fname)]) + fname + raw
    full_data = struct.pack(">I", len(payload)) + payload
    total = (len(full_data) + CHUNK_SIZE - 1) // CHUNK_SIZE
    blocks = []
    for index in range(total):
        start = index * CHUNK_SIZE
        chunk = full_data[start:start + CHUNK_SIZE]
        header = struct.pack(">II", index, total)
        crc = struct.pack(">I", zlib.crc32(header + chunk) & 0xFFFFFFFF)
        blocks.append(header + chunk + crc)
    version = segno.make(blocks[0], error="M", micro=False).version
    return blocks, version


def packet_qr(block, version):
    return segno.make(block, error="L", version=version, micro=False)
