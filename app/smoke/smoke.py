"""Plays the installed app on an emulator the way a person would, and fails if anything is missing or crashes."""
import http.server, json, os, re, subprocess, sys, threading, time
import xml.etree.ElementTree as ET

APP = "com.jondude1.dndcompendium"
OUT = "smoke-shots"
os.makedirs(OUT, exist_ok=True)


def adb(*args, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=90)
    return r.stdout if binary else r.stdout.decode(errors="replace")


def shot(name):
    open(f"{OUT}/{name}.png", "wb").write(adb("exec-out", "screencap", "-p", binary=True))


def nodes():
    tree = dump()
    stuck = next((n["text"] for n in tree if "isn't responding" in (n.get("text") or "")), None)
    if stuck:
        if "Compendium" in stuck:
            print("FAILED:", stuck); shot("failure"); sys.exit(1)
        # The emulator's own home screen sometimes freezes. That isn't what is being tested.
        print("waved away:", stuck)
        at = find("Wait", tree)
        if at:
            adb("shell", "input", "tap", str(at[0]), str(at[1])); time.sleep(2)
        tree = dump()
    return tree


def dump():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    text = adb("shell", "cat", "/sdcard/ui.xml")
    try:
        return [n.attrib for n in ET.fromstring(text[text.index("<"):]).iter("node")]
    except (ValueError, ET.ParseError):
        return []


def find(label, tree):
    for n in tree:
        if label in (n.get("text"), n.get("content-desc")) or label in n.get("content-desc", ""):
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n["bounds"]))
            if x2 > x1 and y2 > y1:
                return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def said(words, tries=8):
    """Waits until some text on screen contains [words]."""
    for _ in range(tries):
        hits = [n.get("text") for n in nodes() if words in (n.get("text") or "")]
        if hits:
            return hits[0]
        time.sleep(1.5)
    return None


def fill(which, words):
    """Types into the [which]th box on the page, counting from 0."""
    boxes = [n for n in nodes() if n.get("class") == "android.widget.EditText"]
    if len(boxes) <= which:
        fail(f"wanted box {which}, saw {len(boxes)}")
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", boxes[which]["bounds"]))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)); time.sleep(1)
    adb("shell", "input", "text", words.replace(" ", "%s")); time.sleep(1)


class Practice(http.server.BaseHTTPRequestHandler):
    """A stand-in for an AI server, so the whole path is played without a key. It picks the first choice and talks a lot."""
    moves, rulings, turned_away = 0, 0, 0

    def known(self):
        """The key has to come back out of the phone's encrypted storage exactly as it was typed."""
        if self.headers.get("Authorization") == "Bearer smoke-key-123":
            return True
        Practice.turned_away += 1
        self.send_response(401); self.send_header("Content-Length", "2"); self.end_headers(); self.wfile.write(b"{}")
        return False

    def answer(self, what):
        body = json.dumps(what).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(body)))
        self.end_headers(); self.wfile.write(body)

    def do_GET(self):
        if self.known():
            self.answer({"object": "list", "data": [{"id": "practice-model"}]})

    def do_POST(self):
        asked = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if not self.known():
            return
        prompt = asked["messages"][-1]["content"]
        if "How does it work?" in prompt:
            Practice.rulings += 1
            words = {"allowed": True, "skill": "Athletics", "dc": 5, "effect": "advantage", "target": "", "x": 0, "y": 0, "damage": "", "type": "", "terrain": "", "because": "The stones are loose."}
        elif "Choose 2." in prompt:
            words = {"choice": 2, "say": ""}
        else:
            Practice.moves += 1
            words = {"choice": 1, "say": "Practice makes perfect"}
        self.answer({"choices": [{"message": {"role": "assistant", "content": "Here you go: " + json.dumps(words)}, "finish_reason": "stop"}], "usage": {"prompt_tokens": 10, "completion_tokens": 5}})

    def log_message(self, *a):
        pass


def crashed():
    log = adb("logcat", "-d", "-v", "brief", "AndroidRuntime:E", "*:S")
    return log if "FATAL EXCEPTION" in log and APP in log else None


def fail(why):
    shot("failure")
    print("FAILED:", why)
    print("On screen:", [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")])
    print(crashed() or adb("logcat", "-d", "-t", "150"))
    sys.exit(1)


def wait_for(*labels, seconds=60):
    end = time.time() + seconds
    while time.time() < end:
        if crashed():
            fail("the app crashed")
        tree = nodes()
        for label in labels:
            if find(label, tree):
                return label
        time.sleep(1)
    fail(f"never saw {labels}")


def tap(label, scroll=False):
    for _ in range(6):
        at = find(label, nodes())
        if at:
            adb("shell", "input", "tap", str(at[0]), str(at[1]))
            print("tapped", label)
            time.sleep(1.5)
            return
        if scroll:
            adb("shell", "input", "swipe", "500", "1500", "500", "700", "300")
        time.sleep(1)
    fail(f"couldn't find {label}")


def check_buttons(density):
    """Jon's rule: anything you tap at the table is at least 48dp each way."""
    small, need = [], 48 * density / 160 - 2
    for n in nodes():
        label = n.get("content-desc") or n.get("text") or ""
        known = label.split(".")[0] in ("Leave the table", "End turn") or ", taking their turn" in label or label.endswith((", unhurt", ", hurt", ", bloodied"))
        if n.get("clickable") == "true" and known:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n["bounds"]))
            if x2 - x1 < need or y2 - y1 < need:
                small.append(f"{label} is {(x2 - x1) * 160 // density} by {(y2 - y1) * 160 // density} dp")
    if small:
        fail("too small to tap: " + "; ".join(small))


def every_size():
    """The same fight on a small phone and a tablet, upright and sideways."""
    for name, size, density in (("small-phone", "720x1280", 320), ("small-phone-sideways", "1280x720", 320), ("tablet", "1200x1920", 240), ("tablet-sideways", "1920x1200", 240)):
        adb("shell", "wm", "size", size); adb("shell", "wm", "density", str(density)); time.sleep(4)
        wait_for("Story"); wait_for("End turn", "Strike", "Back to the campaign", seconds=120)
        shot("size-" + name); check_buttons(density); print("fits:", name)
    adb("shell", "wm", "size", "reset"); adb("shell", "wm", "density", "reset"); time.sleep(4)


def launch():
    adb("shell", "am", "start", "-W", "-n", f"{APP}/compendium.app.android.MainActivity")


threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 8123), Practice).serve_forever, daemon=True).start()
adb("logcat", "-c")
print(adb("install", "-r", sys.argv[1]))
launch()
wait_for("New campaign"); shot("01-home")
tap("Settings"); wait_for("Credits", "Updates"); shot("02-settings"); tap("Back")

# Connect a model on this machine, which the emulator knows as 10.0.2.2.
tap("AI players"); tap("My own server"); wait_for("Find its models")
fill(1, "http://8.8.8.8/v1"); tap("Find its models", scroll=True)
if not said("Use https"):
    fail("plain http to the open internet wasn't refused")
tap("Cancel", scroll=True); tap("My own server"); wait_for("Find its models")
fill(1, "10.0.2.2:8123"); fill(2, "smoke-key-123"); shot("03-server"); tap("Find its models", scroll=True)
wait_for("practice-model"); shot("04-models"); tap("practice-model")
if not said("Works.", tries=20):
    fail("the connection test never passed")
shot("05-connected"); tap("Back")

# As a player: the model takes the other seats, and you take a turn.
tap("New campaign"); wait_for("Your chair"); shot("06-setup")
tap("Start the campaign", scroll=True); wait_for("Start the fight"); shot("07-campaign")
tap("Give every computer seat to My server", scroll=True); shot("08-seats")
for _ in range(3):
    adb("shell", "input", "swipe", "500", "700", "500", "1700", "200")
tap("Start the fight")
wait_for("Map"); shot("09-table")
seen = wait_for("End turn", "Strike", "Back to the campaign", seconds=240); shot("10-your-turn")
while seen == "Strike":
    # Someone is leaving your reach. Answer, and carry on to your own turn.
    tap("Let them go")
    seen = wait_for("End turn", "Strike", "Back to the campaign", seconds=240)
if Practice.moves == 0:
    fail("the model was never asked for a move")
if seen == "End turn":
    # The sword may have nobody in range, and then the app says so instead.
    for weapon in ("Greatsword", "Javelin"):
        tap(weapon)
        if wait_for("Cancel", "Nobody is in range of the " + weapon + ".") == "Cancel":
            shot("11-aiming"); tap("Cancel")
            break
    tap("Try a stunt"); wait_for("Ask the DM"); fill(0, "I leap off the rubble"); shot("12-stunt"); tap("Ask the DM", scroll=True)
    wait_for("Go for it"); shot("13-ruling"); tap("Go for it")
    if Practice.rulings != 1:
        fail(f"asked for {Practice.rulings} rulings, wanted 1")
    tap("Story")
    if not said("DM: Athletics, DC 5"):
        fail("the ruling isn't in the story")
    shot("14-story"); tap("Map"); tap("End turn")
tap("Story")
if not said("says, “Practice makes perfect”", tries=20):
    fail("nobody said their line")
shot("15-spoken"); tap("Sheet"); wait_for("Attacks", "Tamsin"); shot("16-sheet"); tap("Map")

# Turning the phone keeps the fight.
adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
adb("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(3)
wait_for("Story"); shot("17-sideways")
adb("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(2)

# So does the app being killed, and the connection and seats are still there.
adb("shell", "am", "force-stop", APP); launch()
wait_for("The old watchtower"); shot("18-back-again"); tap("The old watchtower")
wait_for("Continue the fight"); before = Practice.moves; tap("Continue the fight"); wait_for("Story"); shot("19-continued")
every_size()
# On your own turn the model has nothing to do, so hand the turn over before checking that it still answers.
for _ in range(20):
    if Practice.moves > before or Practice.turned_away or find("Back to the campaign", nodes()):
        break
    for label in ("End turn", "Let them go"):
        if find(label, nodes()):
            tap(label)
            break
    time.sleep(2)
if Practice.turned_away or (Practice.moves == before and not find("Back to the campaign", nodes())):
    fail(f"after the restart: {Practice.turned_away} questions came without the right key, {Practice.moves - before} moves")
print("model asked for", Practice.moves, "moves,", Practice.moves - before, "of them after the restart")
adb("shell", "input", "keyevent", "BACK"); wait_for("Who plays", "The story so far"); shot("20-story-so-far")
adb("shell", "input", "keyevent", "BACK"); wait_for("New campaign")

# As the DM: undo and house rules are there.
tap("New campaign"); wait_for("Your chair"); tap("Be the DM"); wait_for("House rules"); tap("Start the campaign", scroll=True)
tap("Start the fight"); wait_for("DM"); tap("DM"); wait_for("Undo the last step"); shot("21-dm")
if crashed():
    fail("the app crashed")
print("The app connected a model, played with it, ruled on a stunt, turned, was killed, came back and played on without a crash.")
