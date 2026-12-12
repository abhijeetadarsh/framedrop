import os
import random
import sys
import time
from contextlib import contextmanager

from .packets import GROUP_SIZE, MAX_FPS, packet_qr, prepare_file, recovery_frames

QUIET_ZONE = 4


def terminal_frame(qr):
    # A character cell holds two vertical modules. Include the quiet zone.
    rows = iter(qr.matrix_iter(border=QUIET_ZONE))
    glyphs = " ▄▀█"
    lines = []
    for upper in rows:
        lower = next(rows, bytes(len(upper)))
        lines.append("".join(glyphs[2 * top + bottom] for top, bottom in zip(upper, lower)))
    return "\033[H\033[30;107m" + "\r\n".join(lines) + "\033[0m"


def wait_for_terminal(output, width, required_rows):
    last_size = None
    while True:
        size = os.get_terminal_size(output.fileno())
        if size.columns >= width and size.lines >= required_rows:
            if last_size is not None:
                output.write("\033[2J")
            return
        if size != last_size:
            output.write(
                f"\033[2J\033[HResize to at least {width} columns x {required_rows} rows.\r\n"
                f"Current size: {size.columns} columns x {size.lines} rows.\r\n"
                "Streaming resumes automatically. Ctrl+C to exit."
            )
            output.flush()
        last_size = size
        time.sleep(0.2)


@contextmanager
def navigation_keys():
    if os.name == "nt":
        import msvcrt

        def read_keys():
            while msvcrt.kbhit():
                key = msvcrt.getwch()
                if key in ("\x00", "\xe0"):
                    key = {"K": "h", "H": "k", "M": "l", "P": "j"}.get(msvcrt.getwch(), "")
                yield key

        yield read_keys
        return

    import select
    import termios
    import tty

    fd = sys.stdin.fileno()
    previous = termios.tcgetattr(fd)
    prefix = b""

    def read_keys():
        nonlocal prefix
        while select.select([fd], [], [], 0)[0]:
            data = os.read(fd, 256)
            if not data:
                raise ValueError("Terminal input closed.")
            for byte in data:
                char = bytes([byte])
                if char == b"\x1b":
                    prefix = char
                elif prefix == b"\x1b" and char in (b"[", b"O"):
                    prefix += char
                elif prefix:
                    if len(prefix) == 2:
                        yield {b"A": "k", b"B": "j", b"C": "l", b"D": "h"}.get(char, "")
                    prefix = b""
                else:
                    yield chr(byte)

    try:
        tty.setcbreak(fd)
        yield read_keys
    finally:
        termios.tcsetattr(fd, termios.TCSADRAIN, previous)


def run_cli(path):
    if not (sys.stdin.isatty() and sys.stdout.isatty()):
        raise ValueError("CLI mode needs an interactive terminal to display the QR code.")
    blocks, version = prepare_file(path)
    width, height = packet_qr(blocks[0], version).symbol_size(border=QUIET_ZONE)
    required_rows = (height + 1) // 2 + 1
    output = sys.stdout
    group_count = (len(blocks) + GROUP_SIZE - 1) // GROUP_SIZE
    group = 0
    cached_group = None
    next_frame_at = 0.0
    try:
        with navigation_keys() as read_keys:
            output.write("\033[?1049h\033[?25l\033[2J")
            while True:
                start = group * GROUP_SIZE
                if cached_group != group:
                    frames = blocks[start:start + GROUP_SIZE] + list(recovery_frames(blocks, group))
                    rendered = {}
                    cached_group = group
                order = frames.copy()
                random.shuffle(order)
                status = f"Group {group + 1}/{group_count}  <- h/k | j/l ->"
                for frame in order:
                    wait_for_terminal(output, max(width, len(status)), required_rows)
                    if frame not in rendered:
                        rendered[frame] = terminal_frame(packet_qr(frame, version))
                    delay = next_frame_at - time.monotonic()
                    if delay > 0:
                        time.sleep(delay)
                    output.write(rendered[frame])
                    output.write("\r\n" + status + "\033[K")
                    output.flush()
                    next_frame_at = time.monotonic() + 1 / MAX_FPS
                    selected = group
                    for key in read_keys():
                        if key in ("h", "k"):
                            selected = max(0, selected - 1)
                        elif key in ("j", "l"):
                            selected = min(group_count - 1, selected + 1)
                    if selected != group:
                        group = selected
                        break
    except KeyboardInterrupt:
        pass
    finally:
        output.write("\033[0m\033[?25h\033[?1049l")
        output.flush()
