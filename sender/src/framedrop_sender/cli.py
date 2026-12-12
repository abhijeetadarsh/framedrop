import os
import random
import sys
import time

from .packets import MAX_FPS, packet_qr, prepare_file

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


def run_cli(path):
    if not sys.stdout.isatty():
        raise ValueError("CLI mode needs an interactive terminal to display the QR code.")
    blocks, version = prepare_file(path)
    width, height = packet_qr(blocks[0], version).symbol_size(border=QUIET_ZONE)
    required_rows = (height + 1) // 2
    output = sys.stdout
    order = list(range(len(blocks)))
    try:
        output.write("\033[?1049h\033[?25l\033[2J")
        while True:
            random.shuffle(order)
            for index in order:
                wait_for_terminal(output, width, required_rows)
                output.write(terminal_frame(packet_qr(blocks[index], version)))
                output.flush()
                time.sleep(1 / MAX_FPS)
    except KeyboardInterrupt:
        pass
    finally:
        output.write("\033[0m\033[?25h\033[?1049l")
        output.flush()
