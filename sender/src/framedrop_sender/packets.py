import hashlib
import io
import struct
import zipfile
import zlib
from pathlib import Path

import segno

# A version 26 QR at error level M holds 1059 bytes, including our 12-byte header and CRC.
CHUNK_SIZE = 1047
MAX_FPS = 20
GROUP_SIZE = 40
RECOVERY_COUNT = 10


def _field_tables():
    # GF(256) with primitive polynomial 0x11d.
    powers = [1]
    for _ in range(254):
        value = powers[-1] << 1
        powers.append(value ^ 0x11D if value & 256 else value)
    logs = {value: index for index, value in enumerate(powers)}
    return [
        bytes(0 if value == 0 else powers[(logs[value] - logs[divisor]) % 255]
              for value in range(256))
        for divisor in range(1, 64)
    ]


_DIVISION = _field_tables()


def packet(index, total, chunk):
    # The top two bits of the total select the group format (11 = 40 data + 10 recovery, with a required SHA-256 digest).
    content = struct.pack(">II", index, total | 0xC0000000) + chunk
    return content + struct.pack(">I", zlib.crc32(content))


def recovery_frames(blocks, group):
    start = group * GROUP_SIZE
    chunks = [block[8:-4] for block in blocks[start:start + GROUP_SIZE]]
    width = len(chunks[0])
    for row in range(RECOVERY_COUNT):
        parity = 0
        for column, chunk in enumerate(chunks):
            # Systematic Cauchy Reed–Solomon: coefficient 1 / (column XOR (GROUP_SIZE + row)).
            divisor = column ^ (GROUP_SIZE + row)
            scaled = chunk.translate(_DIVISION[divisor - 1]).ljust(width, b"\0")
            parity ^= int.from_bytes(scaled, "big")
        # High bit distinguishes recovery frames. Preserve the final chunk's exact length.
        index = 0x80000000 | (group << 15) | (row << 11) | len(chunks[-1])
        yield packet(index, len(blocks), parity.to_bytes(width, "big"))


def zip_directory(directory):
    buffer = io.BytesIO()
    pending = [directory]
    with zipfile.ZipFile(
        buffer, "w", zipfile.ZIP_DEFLATED, compresslevel=9, strict_timestamps=False
    ) as archive:
        while pending:
            for entry in pending.pop().iterdir():
                if entry.is_symlink():
                    continue
                relative_path = entry.relative_to(directory)
                if entry.is_dir():
                    archive.write(entry, relative_path)
                    pending.append(entry)
                elif entry.is_file():
                    archive.write(entry, relative_path)
    return buffer.getvalue()


def prepare_file(path):
    path = Path(path)
    is_directory = path.is_dir()
    if is_directory:
        name = path.name
        if name in ("", ".."):
            name = path.resolve().name or "archive"
        # The wire format reserves a single byte for the filename length.
        stem = name.encode("utf-8")[:251].decode("utf-8", errors="ignore")
        fname = (stem + ".zip").encode("utf-8")
        raw = zip_directory(path)
    else:
        fname = path.name.encode("utf-8")[:255]
        raw = path.read_bytes()
    payload = bytes([len(fname)]) + fname + raw
    full_data = struct.pack(">I", len(payload)) + payload
    if is_directory:
        full_data += b"FD-DIR"
    # Hash the complete envelope, including the filename and directory marker.
    full_data = hashlib.sha256(full_data).digest() + full_data
    total = (len(full_data) + CHUNK_SIZE - 1) // CHUNK_SIZE
    blocks = []
    for index in range(total):
        start = index * CHUNK_SIZE
        chunk = full_data[start:start + CHUNK_SIZE]
        blocks.append(packet(index, total, chunk))
    version = segno.make(blocks[0], error="M", micro=False).version
    return blocks, version


def packet_qr(block, version):
    return segno.make(block, error="L", version=version, micro=False)
