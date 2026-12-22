#!/usr/bin/env python3
"""Voile un fichier (ou l'entrée standard) comme le lit NutkinCore.Veil : veil.py [source] destination."""
import base64, pathlib, sys

PAD = b"reserve-d-ecureuil"
*source, target = sys.argv[1:]
data = pathlib.Path(source[0]).read_bytes() if source else sys.stdin.buffer.read()
pathlib.Path(target).parent.mkdir(parents=True, exist_ok=True)
pathlib.Path(target).write_bytes(base64.b64encode(bytes(b ^ PAD[i % len(PAD)] for i, b in enumerate(data))))
