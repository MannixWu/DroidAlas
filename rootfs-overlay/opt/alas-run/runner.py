#!/usr/bin/env python3
"""Starts ALAS's scheduler loop (same call as ALAS's own ProcessManager.run_process with func='alas').
Lives outside the ALAS tree so the upstream sources stay untouched."""
import os
import sys

os.chdir('/opt/alas')
if '/opt/alas' not in sys.path:
    sys.path.insert(0, '/opt/alas')

from alas import AzurLaneAutoScript

if __name__ == '__main__':
    name = os.environ.get('ALAS_CONFIG', 'alas')
    AzurLaneAutoScript(config_name=name).loop()
