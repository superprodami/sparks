"""Presses Allow on Chrome's remote-debugging prompt for the one connection server.mjs is making.

Started right before the connection and stopped right after it. Only a window Chrome opens in that time, whose
title names remote debugging, is touched, and at most one prompt is approved.
"""
import sys
import threading

from ok_use.browser import _Approver, user_browsers


class OneApproval(_Approver):
    def _approve(self, ok, hwnd):
        from ok_use import win32
        title = win32.window_text(hwnd).casefold()
        if self.approved or not ('远程调试' in title or 'remote debugging' in title):
            return False
        return super()._approve(ok, hwnd)


entry = next((b for b in user_browsers() if b['channel'] == 'chrome'), None)
if entry is None:
    sys.exit(1)
worker = OneApproval(entry, 35)
worker.start()
threading.Thread(target=lambda: (sys.stdin.read(), worker.stop_event.set()), daemon=True).start()
print('ready', flush=True)
worker.join()
print('approved', len(worker.approved), 'errors', worker.errors[-1:], file=sys.stderr)
