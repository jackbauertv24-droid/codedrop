"""Uses CodeDrop on an emulated phone the way an owner would, against a pretend Bark server.

Taps through the setup, then sends SMS to the phone in different situations and
checks what reaches the server: normally, with the screen off, offline, after a
restart, and after an update. All data is invented.
"""
import http.server, json, re, ssl, subprocess, sys, threading, time, urllib.parse
import xml.etree.ElementTree as ET

API = int(sys.argv[1])
APP = "io.github.jackbauertv24droid.codedrop"
KEY = "k" * 32
SENDER = "+85291234567"
notes = []          # what "Bark" received, decrypted
offered = [1]       # the version the pretend GitHub offers


class Server(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"])).decode()
        form = dict(urllib.parse.parse_qsl(body))
        ok = self.path == "/device123"
        if ok:
            out = subprocess.run(["openssl", "enc", "-d", "-aes-256-cbc", "-a", "-A", "-K", KEY.encode().hex(), "-iv", form["iv"].encode().hex()],
                                 input=form["ciphertext"].encode(), capture_output=True, check=True).stdout
            notes.append(json.loads(out))
            print("   Bark received:", notes[-1]["title"], "|", notes[-1]["body"].replace("\n", " / "), flush=True)
        self.reply(200 if ok else 400, b"{}")

    def do_GET(self):
        v = offered[0]
        apk = open(f"e2e/v{v}.apk", "rb").read()
        files = {"/releases/latest/download/version.txt": f"{v} {__import__('hashlib').sha256(apk).hexdigest()}\n".encode(),
                 f"/releases/download/v{v}/codedrop.apk": apk}
        self.reply(200 if self.path in files else 404, files.get(self.path, b""))

    def reply(self, code, data):
        self.send_response(code)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *a):
        pass


def adb(*args, check=True, timeout=120):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    out = r.stdout.decode(errors="replace")
    if check and r.returncode:
        raise RuntimeError(f"adb {' '.join(args)}: {out} {r.stderr.decode(errors='replace')}")
    return out


def sh(cmd, check=True):
    return adb("shell", cmd, check=check)


def step(s):
    print(f"== {s}", flush=True)


def wait(what, test, seconds):
    end = time.time() + seconds
    while time.time() < end:
        r = test()
        if r is not None and r is not False: # a screen element without children counts as false
            return r
        time.sleep(1)
    raise AssertionError(f"waited {seconds} s for: {what}")


def booted():
    adb("wait-for-device", timeout=400)
    wait("the phone to start", lambda: sh("getprop sys.boot_completed", check=False).strip() == "1", 400)
    wait("the package manager", lambda: "package:" in sh("pm path android", check=False), 60)
    time.sleep(5)
    sh("input keyevent 82; wm dismiss-keyguard", check=False)


# ---- the screen ----

def nodes():
    for _ in range(5):
        sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml >/dev/null 2>&1", check=False)
        x = sh("cat /sdcard/ui.xml 2>/dev/null", check=False)
        if x.strip().endswith("</hierarchy>"):
            return list(ET.fromstring(x[x.index("<?xml"):]).iter("node"))
        time.sleep(1)
    return []


def find(pattern, attr="text", cls=""):
    for n in nodes():
        if re.fullmatch(pattern, n.get(attr, ""), re.I) and cls in n.get("class", ""):
            return n
    return None


def tap_node(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
    time.sleep(1.5)


def scroll(down=True):
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    a, b = (h * 7 // 10, h * 4 // 10) if down else (h * 3 // 10, h * 9 // 10)
    sh(f"input swipe {w // 2} {a} {w // 2} {b} 600")
    time.sleep(1)


def seek(pattern, attr="text", cls=""):
    """Finds something in the app, scrolling from the top if necessary."""
    n = find(pattern, attr, cls)
    if n is not None:
        return n
    for _ in range(4):
        scroll(down=False)
    for _ in range(12):
        n = find(pattern, attr, cls)
        if n is not None:
            return n
        scroll()
    raise AssertionError(f"not on the screen: {pattern}")


def tap(pattern, seconds=20, **kw):
    print("   tap", pattern, flush=True)
    tap_node(wait(f"'{pattern}' on the screen", lambda: find(pattern, **kw), seconds))


def picture(name):
    with open(f"out/{API}-{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)


def hide_keyboard():
    """So that the next tap cannot land on it. Only Android 16 shows it here; on the others, Back would leave the app."""
    if API >= 36:
        time.sleep(1.5)
        if re.search("(mInputShown|mIsInputViewShown)=true", sh("dumpsys input_method", check=False)):
            sh("input keyevent 4")
            time.sleep(1.5)


def open_app():
    sh(f"am start -W -n {APP}/.MainActivity")
    time.sleep(3)


def back_to_app():
    for _ in range(3):
        if APP in sh("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|ResumedActivity'", check=False):
            return
        sh("input keyevent 4")
        time.sleep(1.5)
    open_app()


# ---- the checks ----

def sms(text):
    adb("emu", "sms", "send", SENDER, text)


def arrives(what, seconds=60, since=0, **want):
    def test():
        return next((n for n in notes[since:] if all(v in n.get(k, "") for k, v in want.items())), None)
    return wait(what, test, seconds)


def code_arrives(code, seconds=60):
    n = arrives(f"code {code}", seconds, title=f"code {code}")
    assert n["copy"] == code and n["level"] == "timeSensitive", n
    assert SENDER in n["title"].replace(" ", "") and "Test phone" in n["body"] and "SIM" in n["body"], n


def setup():
    step("Install and set up by hand")
    adb("install", "e2e/v1.apk", timeout=300)
    open_app()
    picture("1-first-start")

    tap_node(seek("Make default"))
    if API >= 29:
        tap("CodeDrop")
        tap("Set as default")
    else:
        tap("Yes")
    # Android closes its question itself when it is done; Back before that would cancel it.
    wait("being the default SMS app", lambda: find("CodeDrop") is not None and find("CodeDrop must be the default SMS app.*") is None and find("Set as default|Yes") is None, 30)

    for button in ("Allow", "Let it run", "Allow updates"):
        if button == "Allow" and find("To tell the SIMs apart.*") is None:
            print("   the Phone permission came with being the default SMS app")
            continue
        tap_node(seek(button))
        if button == "Allow updates":
            tap("Allow from this source")
        else:
            tap("Allow")
        back_to_app()

    for label, text in (("Phone name", "Test%sphone"), ("Bark server", "https://10.0.2.2:8443"), ("Bark device key", "device123"),
                        (r"Bark encryption key \(32 characters\)", KEY)):
        tap_node(seek(label, attr="content-desc", cls="EditText"))
        sh(f"input text '{text}'")
        hide_keyboard()
    picture("2-settings")
    tap_node(seek("Save and send a test"))
    arrives("the test message", title="Test phone: test")
    tap("OK")
    seek("Working")
    picture("3-working")


def main():
    step("Start the phone")
    booted()
    sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
    sh("settings put global verifier_verify_adb_installs 0; settings put secure show_ime_with_hard_keyboard 0; svc power stayon true")
    setup()

    step("An SMS with a code")
    sms("Your code is 482913. Do not share it.")
    code_arrives("482913")

    step("An SMS without a code")
    sms("Dinner at eight")
    n = arrives("the message", body="Dinner at eight")
    assert "copy" not in n, n

    step("With the screen off")
    sh("svc power stayon false; input keyevent 223")
    time.sleep(5)
    sms("Your code is 551177")
    code_arrives("551177")

    step("Offline: kept, and sent when the connection is back")
    if API < 29: # there the shell may not switch Wi-Fi off, but root may
        adb("root")
        time.sleep(3)
        adb("wait-for-device")
    sh("svc wifi disable; svc data disable")
    wait("the connection to end", lambda: "Active default network: none" in sh("dumpsys connectivity | grep 'Active default network'", check=False), 60)
    sms("Your code is 660022")
    time.sleep(15)
    assert not any("660022" in n["title"] for n in notes), "arrived although offline"
    sh("svc wifi enable; svc data enable")
    code_arrives("660022", 240)

    step("Restart: works without anybody opening the app")
    before = len(notes) # an earlier message about a restart does not count
    adb("reboot")
    time.sleep(10)
    booted()
    n = arrives("the message about the restart", 240, since=before, title="OK", body="Phone restarted")
    assert n["level"] == "passive" and n["group"] == "CodeDrop status", n
    sms("Your code is 773344")
    code_arrives("773344", 120)

    step("Update")
    offered[0] = 2
    sh(f"cmd jobscheduler run -f {APP} 2")
    if API >= 31:
        print("   without a tap")
    else:
        open_app()
        tap_node(wait("the offer to update", lambda: find("Update", cls="Button"), 60))
        tap("Install", 60, cls="Button") # Android's question, not the app's own Update button
    n = arrives("the message about the update", 180, title="OK \u00B7 v2", body="App updated")
    assert "versionCode=2" in sh(f"dumpsys package {APP}")
    sms("Your code is 884455")
    code_arrives("884455", 120)
    open_app()
    seek("Working")
    picture("4-updated")

    step("Nothing arrived twice, and nothing went wrong unnoticed")
    codes = [n["copy"] for n in notes if n["group"] == "CodeDrop" and "copy" in n]
    assert codes == ["482913", "551177", "660022", "773344", "884455"], codes
    problems = [n["title"] for n in notes if re.search(r"E\d\d", n["title"])]
    assert not problems, problems
    print(f"PASSED on API {API}", flush=True)


ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
ctx.load_cert_chain("e2e/server.crt", "e2e/server.key")
server = http.server.ThreadingHTTPServer(("127.0.0.1", 8443), Server)
server.socket = ctx.wrap_socket(server.socket, server_side=True, do_handshake_on_connect=False)
threading.Thread(target=server.serve_forever, daemon=True).start()
try:
    main()
except Exception as e:
    print(f"FAILED on API {API}: {type(e).__name__}: {e}", flush=True)
    try:
        picture("failed")
        print("On the screen:", [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")])
        log = adb("logcat", "-d", "-t", "4000", check=False)
        open(f"out/{API}-logcat.txt", "w").write(log)
        print("\n".join([l for l in log.splitlines() if "codedrop" in l.lower()][-25:]))
        print("-- crashes:\n" + "\n".join(adb("logcat", "-b", "crash", "-d", check=False).splitlines()[-25:]))
        print("-- memory:\n" + "\n".join(sh("cat /proc/meminfo", check=False).splitlines()[:3]))
    except Exception as e2:
        print("no details:", e2)
    sys.exit(1)
