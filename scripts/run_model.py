#!/usr/bin/env python3
"""Runs a LiteRT model for `replay.sh detect`. It reads pictures on stdin and writes results on stdout.

A picture is the model's input as 32-bit floats. A result is its length in bytes, as a 32-bit number, then its floats.
"""

import os
import sys

import numpy as np
from ai_edge_litert.interpreter import Interpreter

model = Interpreter(sys.argv[1], num_threads=os.cpu_count())
model.allocate_tensors()
[picture], [result] = model.get_input_details(), model.get_output_details()
size = int(np.prod(picture["shape"])) * 4
while data := sys.stdin.buffer.read(size):
    model.set_tensor(picture["index"], np.frombuffer(data, "<f4").reshape(picture["shape"]))
    model.invoke()
    values = model.get_tensor(result["index"]).astype("<f4").tobytes()
    sys.stdout.buffer.write(len(values).to_bytes(4, "little") + values)
    sys.stdout.buffer.flush()
