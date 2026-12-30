#!/usr/bin/env python3
"""Runs the upstream ALAS WebUI (gui.py) with a reload loop like gui.py's own one.

ALAS's gui.py builds a multiprocessing.Event for that loop; POSIX semaphores need
hard links and Android's SELinux refuses hard links for apps, so that Event cannot be
created here.  This launcher does the same job with a pipe: fork a child that runs
gui.func(ev), and when the updater sets ev (reload requested) kill the child and fork
a fresh one, which imports the updated code.

Nothing inside /opt/alas is modified."""
import os
import sys
import threading

ALAS = "/opt/alas"
if ALAS not in sys.path:
    sys.path.insert(0, ALAS)
os.chdir(ALAS)

import gui  # noqa: E402  (upstream launcher; its __main__ block is guarded)


class ReloadEvent(threading.Event):
    """threading.Event that also tells the parent through a pipe when set()."""

    def __init__(self, wfd):
        threading.Event.__init__(self)
        self._wfd = wfd

    def set(self):
        threading.Event.set(self)
        try:
            os.write(self._wfd, b"1")
        except OSError:
            pass


def main():
    while True:
        r, w = os.pipe()
        pid = os.fork()
        if pid == 0:
            os.close(r)
            gui.func(ReloadEvent(w))
            os._exit(0)
        os.close(w)
        reload = False
        while True:
            try:
                if os.read(r, 1):
                    reload = True
            except InterruptedError:
                continue
            except OSError:
                pass
            break
        os.close(r)
        if reload:
            try:
                os.kill(pid, 9)
            except OSError:
                pass
        try:
            os.waitpid(pid, 0)
        except OSError:
            pass
        if not reload:
            break


if __name__ == "__main__":
    main()
