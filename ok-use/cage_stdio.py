"""Cage reserves run_command. Translate that one MCP name on stdio only."""
import json
import subprocess
import sys
import threading

ALIAS = "ok_use_run_command"


def forward(child, lists):
    try:
        for line in sys.stdin.buffer:
            msg = json.loads(line)
            if msg.get("method") == "tools/list":
                lists.add(msg["id"])
            elif msg.get("method") == "tools/call" and msg["params"]["name"] == ALIAS:
                msg["params"]["name"] = "run_command"
                line = json.dumps(msg).encode() + b"\n"
            child.stdin.write(line)
            child.stdin.flush()
    except (BrokenPipeError, OSError):
        pass
    finally:
        child.stdin.close()


if __name__ == "__main__":
    child = subprocess.Popen([sys.executable, "-I", "-m", "ok_use"],
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    lists = set()
    threading.Thread(target=forward, args=(child, lists), daemon=True).start()
    try:
        for line in child.stdout:
            if lists:
                msg = json.loads(line)
                if "method" not in msg and msg.get("id") in lists:
                    lists.discard(msg["id"])
                    for tool in msg.get("result", {}).get("tools", []):
                        if tool["name"] == "run_command":
                            tool["name"] = ALIAS
                    line = json.dumps(msg).encode() + b"\n"
            sys.stdout.buffer.write(line)
            sys.stdout.buffer.flush()
    finally:
        if child.poll() is None:
            child.terminate()
        child.wait()
