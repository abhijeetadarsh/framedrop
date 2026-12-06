import argparse

if __package__:
    from . import framedrop_sender
else:
    import framedrop_sender


def main():
    parser = argparse.ArgumentParser(description="Stream a file or folder as a sequence of QR codes.")
    parser.add_argument("--cli", metavar="PATH", help="stream a file or zip a folder in the terminal (Ctrl+C to exit)")
    args = parser.parse_args()
    if args.cli is None:
        framedrop_sender.run_gui()
    else:
        try:
            framedrop_sender.run_cli(args.cli)
        except (OSError, ValueError) as exc:
            parser.exit(1, f"{parser.prog}: {exc}\n")


if __name__ == "__main__":
    main()
