import io
import struct
import zipfile
import zlib
from pathlib import Path

import segno

# A version 26 QR at error level M holds 1059 bytes, including our 12-byte header and CRC.
CHUNK_SIZE = 1047
MAX_FPS = 10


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
    # Older receivers read only the declared payload and save the directory ZIP.
    if is_directory:
        full_data += b"FD-DIR"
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
