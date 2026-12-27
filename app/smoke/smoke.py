"""Plays the installed app on an emulator the way a person would, and fails if anything is missing or crashes."""
import os, re, subprocess, sys, time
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
        wait_for("Story"); wait_for("End turn", "Strike", "Back to the start", seconds=120)
        shot("size-" + name); check_buttons(density); print("fits:", name)
    adb("shell", "wm", "size", "reset"); adb("shell", "wm", "density", "reset"); time.sleep(4)


def launch():
    adb("shell", "am", "start", "-W", "-n", f"{APP}/compendium.app.android.MainActivity")


adb("logcat", "-c")
print(adb("install", "-r", sys.argv[1]))
launch()
wait_for("New fight"); shot("1-home")
tap("Settings"); wait_for("Credits", "Updates"); shot("2-settings"); tap("Back")

# As a player: start, let the computer play, take a turn.
tap("New fight"); wait_for("Your chair"); shot("3-setup")
tap("Start the fight", scroll=True)
wait_for("Map"); shot("4-table")
seen = wait_for("End turn", "Strike", "Back to the start", seconds=180); shot("5-your-turn")
if seen == "End turn":
    # The sword may have nobody in range, and then the app says so instead.
    for weapon in ("Greatsword", "Javelin"):
        tap(weapon)
        if wait_for("Cancel", "Nobody is in range of the " + weapon + ".") == "Cancel":
            shot("6-aiming"); tap("Cancel")
            break
    tap("More"); tap("Dodge"); shot("7-dodged")
    tap("End turn")
tap("Story"); shot("8-story"); tap("Sheet"); wait_for("Attacks", "Tamsin"); shot("9-sheet"); tap("Map")

# Turning the phone keeps the fight.
adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
adb("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(3)
wait_for("Story"); shot("10-sideways")
adb("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(2)

# So does the app being killed.
adb("shell", "am", "force-stop", APP); launch()
wait_for("Continue the fight"); shot("11-back-again"); tap("Continue the fight"); wait_for("Story"); shot("12-continued")
every_size()
adb("shell", "input", "keyevent", "BACK"); wait_for("New fight")

# As the DM: undo and house rules are there.
tap("New fight"); wait_for("Your chair"); tap("Be the DM"); wait_for("House rules"); tap("Start the fight", scroll=True)
wait_for("DM"); tap("DM"); wait_for("Undo the last step"); shot("13-dm")
if crashed():
    fail("the app crashed")
print("The app started, played, turned, was killed, came back and played on without a crash.")
