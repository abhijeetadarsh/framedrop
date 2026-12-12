import argparse

if __package__:
    from . import framedrop_sender
else:
    import framedrop_sender


def main():
    parser = argparse.ArgumentParser(description="Stream a file or folder as a sequence of QR codes.")
    parser.add_argument("path", metavar="PATH", help="file or folder to stream (Ctrl+C to exit)")
    args = parser.parse_args()
    try:
        framedrop_sender.run_cli(args.path)
    except (OSError, ValueError) as exc:
        parser.exit(1, f"{parser.prog}: {exc}\n")


if __name__ == "__main__":
    main()
