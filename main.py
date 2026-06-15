#!/usr/bin/env python3
"""Shim for backward compatibility — delegates to cli.main."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from cli.main import main

if __name__ == "__main__":
    main()
