"""FrameDrop QR sender."""

from .cli import run_cli


def run_gui():
    from .gui import ShotgunSenderApp
    import tkinter as tk

    root = tk.Tk()
    ShotgunSenderApp(root)
    root.mainloop()
