"""Tries the app on a Mac with nobody at it. Each copy has a folder of its own and hears a pretend microphone.

    python3 -i scripts/drive/mac.py
    >>> glaud = Glaud("/tmp/try").start()
    >>> glaud.press("Record"); player = play({"BlackHole 2ch": "lecture.wav"}); player.wait(); glaud.press("Stop")
    >>> glaud.text(); glaud.quit()

Driver.java presses the buttons and says what else can be done. A sound becomes the microphone by playing it into a
virtual device, such as BlackHole. Only one test at a time can use the same one, or Glaud hears two at once. Without a
virtual device, take microphone="silence".

It never records with a real microphone: it asks macOS before each recording and right after it began. But if a virtual
device goes away during a recording, Glaud takes the Mac's own. So never let that happen.

Notifications are only noted, see notifications(). With notifications=True, macOS really shows them on the screen and keeps
them in its Notification Center. Only do that with an app from scripts/install-mac.sh, because macOS ties the permission
to its signature.
"""
import atexit, json, os, pathlib, shutil, subprocess, sys, tempfile, time

HERE = pathlib.Path(__file__).resolve().parent
TOOLS = pathlib.Path(tempfile.gettempdir()) / "glaud-drive"
running, players = [], []
atexit.register(lambda: [copy.quit() for copy in running] + [player.kill() for player in players])  # also when a script fails


def run(*command, **more) -> str:
    return subprocess.run([str(part) for part in command], capture_output=True, text=True, **more).stdout


def tool(name: str) -> pathlib.Path:
    """The helper for the buttons or the one for sound, built again after every change."""
    source, built = HERE / name, TOOLS / (name + ".built")
    if not built.exists() or built.stat().st_mtime < source.stat().st_mtime:
        TOOLS.mkdir(exist_ok=True)
        if name.endswith(".swift"):
            subprocess.run(["swiftc", "-O", source, "-o", built], check=True)
        else:
            classes = TOOLS / "classes"
            shutil.rmtree(classes, ignore_errors=True)
            (TOOLS / "manifest").write_text("Premain-Class: Driver\nCan-Redefine-Classes: true\n")
            java = pathlib.Path(os.environ["JAVA_HOME"], "bin") if "JAVA_HOME" in os.environ else pathlib.Path()
            subprocess.run([java / "javac", "-d", classes, source], check=True)
            subprocess.run([java / "jar", "cfm", built, TOOLS / "manifest", "-C", classes, "."], check=True)
    return built


def play(files: dict, at: float = 0) -> subprocess.Popen:
    """Plays each file into a sound device, all from the same moment on, which is the first thing it prints."""
    players.append(subprocess.Popen([tool("sound.swift"), "play", str(at), *(f"{device}={file}" for device, file in files.items())], stdout=subprocess.PIPE, text=True))
    return players[-1]


def real_microphone_is_on() -> bool:
    return run(tool("sound.swift"), "microphones").startswith("on")


def until(what, seconds: float = 30, every: float = 0.2):
    """What [what] returns once it is something, or None. It may fail until then, such as for a file that is not there yet."""
    end = time.time() + seconds
    while time.time() < end:
        try:
            if found := what():
                return found
        except (OSError, ValueError, LookupError, RuntimeError):
            pass
        time.sleep(every)


class Glaud:
    def __init__(self, folder: str, microphone: str = "BlackHole 2ch", app: str = "/Applications/Glaud.app", models: bool = True, notifications: bool = False):
        self.folder, self.microphone, self.app, self.shows = pathlib.Path(folder).resolve(), microphone, app, notifications
        self.folder.mkdir(parents=True, exist_ok=True)
        if models and not (self.folder / "models").exists():
            run("cp", "-cR", pathlib.Path.home() / "Glaud/models", self.folder / "models")  # a clone, which takes no space

    def start(self):
        for file in ("commands", "driver.log"):
            (self.folder / file).unlink(missing_ok=True)
        sound = "-Dglaud.fakeMicrophone=1" if self.microphone == "silence" else f'"-Djavax.sound.sampled.TargetDataLine=#{self.microphone}"'
        options = f"-Dglaud.home={self.folder} -Dapple.awt.UIElement=true -javaagent:{tool('Driver.java')}={self.folder} {sound}"
        options += "" if self.shows else " -Dglaud.keepNotifications=1"
        running.append(self)
        run("open", "-n", "-g", "--env", "JAVA_TOOL_OPTIONS=" + options, self.app)
        if not until(self.says, 40):
            raise RuntimeError(f"Glaud did not start in {self.folder}")
        return self

    def do(self, command: str, seconds: float = 15) -> list:
        """One of the commands in Driver.java. Returns what it wrote, without the lines that say that it worked."""
        log = self.folder / "driver.log"
        before = len(log.read_text())
        with open(self.folder / "commands", "a") as commands:
            commands.write(command + "\n")
        answer = until(lambda: (lambda new: new if "\ndone" in new or "failed:" in new else None)(log.read_text()[before:]), seconds, 0.05)
        if answer is None or "failed:" in answer:
            raise RuntimeError(f"{command}: {answer}")
        return [line[2:] for line in answer.splitlines() if line.startswith("  ")]

    def says(self) -> list:
        return self.do("says", 3)

    def notifications(self) -> list:
        """What it would have shown since it started, as "title | text"."""
        return [line.split(": ", 1)[1] for line in (self.folder / "driver.log").read_text().splitlines() if line.startswith("notification: ")]

    def press(self, text: str, seconds: float = 10, last: bool = False):
        records = text in ("Record", "Resume", "Continue recording")
        if records and real_microphone_is_on():
            raise SystemExit("Somebody is using a microphone. Try again later.")
        if records and self.microphone != "silence" and self.microphone not in run("system_profiler", "SPAudioDataType"):
            raise SystemExit(f"There is no {self.microphone}, so Glaud would take a real microphone.")
        if not until(lambda: self.do(("last " if last else "click ") + text) is not None, seconds):
            raise RuntimeError(f"Nothing says {text}: {self.says()}")
        if records and until(real_microphone_is_on, 1.5):
            self.quit()
            raise SystemExit("Stopped, because a real microphone is on.")

    def recordings(self) -> list:
        """What is known about each of them, the newest last."""
        return sorted((json.loads(file.read_text()) for file in self.folder.glob("recordings/*/recording.json")), key=lambda it: it["createdAtMs"])

    def text(self, seconds: float = 300) -> str:
        """The transcript of the newest one. A first version has no speakers yet, so this waits until nothing is left to do."""
        def finished():
            newest = self.recordings()[-1]
            file = self.folder / "recordings" / newest["id"] / "transcript.json"
            return json.loads(file.read_text()) if newest.get("durationMs") and not newest.get("attempts") else None
        found = until(finished, seconds, 1)
        return "\n".join(segment["text"] for segment in found["segments"]) if found else ""

    def quit(self):
        for pid in run("lsof", "-t", self.folder / ".lock").split():
            os.kill(int(pid), 15)
        until(lambda: not run("lsof", "-t", self.folder / ".lock"), 15)


if sys.platform != "darwin":
    raise SystemExit("This is for a Mac. On Windows, scripts/check-windows.py does the same.")
