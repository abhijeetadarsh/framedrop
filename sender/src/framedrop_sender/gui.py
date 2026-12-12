import io
import os
import random
import threading
import tkinter as tk
from tkinter import filedialog

from .packets import MAX_FPS, packet_qr, prepare_file

SCALE = 6


class ShotgunSenderApp:
    def __init__(self, root):
        self.root = root
        self.root.title("Adaptive Speed Sender (Live Render)")
        self.root.geometry("600x650")

        self.file_blocks = []
        self.is_streaming = False
        self.packet_order = []
        self.current_idx = 0
        self.qr_version = None
        self.cycle_count = 0

        inputs = tk.Frame(root)
        inputs.pack(pady=10)
        tk.Button(
            inputs, text="Select File", command=lambda: self.load_path(filedialog.askopenfilename())
        ).pack(side="left")
        tk.Button(
            inputs, text="Select Folder", command=lambda: self.load_path(filedialog.askdirectory(mustexist=True))
        ).pack(side="left")
        self.lbl_status = tk.Label(root, text="Waiting...", font=("Arial", 12))
        self.lbl_status.pack()
        self.qr_label = tk.Label(root)
        self.qr_label.pack(expand=True)
        self.btn_start = tk.Button(
            root, text="Start Stream", command=self.toggle_stream, state="disabled", bg="gray"
        )
        self.btn_start.pack(pady=10)

        self.root.bind('<q>', lambda e: self.force_exit())
        self.root.protocol("WM_DELETE_WINDOW", self.force_exit)

        self.exit_thread = threading.Thread(target=self.terminal_listener, daemon=True)
        self.exit_thread.start()

    def terminal_listener(self):
        """Listens for 'q' in the terminal to kill app instantly."""
        print("--- CONTROLS ---")
        print("Press 'q' + Enter in this terminal to exit instantly.")
        print("Press 'Ctrl+C' to exit instantly.")
        print("------------------")
        while True:
            try:
                user_input = input()
                if user_input.strip().lower() == 'q':
                    self.force_exit()
            except (EOFError, KeyboardInterrupt):
                self.force_exit()

    def force_exit(self):
        print("\nExiting immediately...")
        os._exit(0)

    def load_path(self, path):
        if not path:
            return

        try:
            self.file_blocks, self.qr_version = prepare_file(path)
            print(f"Locked QR Version to: {self.qr_version}")
            self.lbl_status.config(text=f"Loaded: {len(self.file_blocks)} blocks")
            self.btn_start.config(state="normal", bg="green")
        except Exception as e:
            print(f"Error loading file: {e}")

    def toggle_stream(self):
        self.is_streaming = not self.is_streaming
        if self.is_streaming:
            self.btn_start.config(text="Stop", bg="red")
            self.cycle_count = 0
            self.start_new_cycle()
            self.stream_loop()
        else:
            self.btn_start.config(text="Start", bg="green")

    def start_new_cycle(self):
        self.packet_order = list(range(len(self.file_blocks)))
        random.shuffle(self.packet_order)
        self.current_idx = 0
        self.cycle_count += 1

        mode = "BLITZ (100%)" if self.cycle_count == 1 else "RANDOM CLEANUP"
        print(f"Cycle {self.cycle_count}: {mode}")

    def stream_loop(self):
        if not self.is_streaming:
            return

        if self.current_idx >= len(self.packet_order):
            self.start_new_cycle()

        block_id = self.packet_order[self.current_idx]
        data = self.file_blocks[block_id]
        buff = io.BytesIO()
        packet_qr(data, self.qr_version).save(buff, kind='png', scale=SCALE)
        img = tk.PhotoImage(data=buff.getvalue())

        self.qr_label.config(image=img)
        self.qr_label.image = img

        self.current_idx += 1

        self.lbl_status.config(text=(
            f"Cycle {self.cycle_count} | Packet {self.current_idx}/{len(self.file_blocks)}\n"
            f"Target Speed: {MAX_FPS} FPS"
        ))

        self.root.after(1000 // MAX_FPS, self.stream_loop)
