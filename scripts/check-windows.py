"""Checks what can be checked about Glaud on Windows without anyone at the computer.

    python scripts/check-windows.py                      all of it, after building the app and running the tests
    python scripts/check-windows.py recording pictures   only these parts, with the app as it was last built

The parts are recording (it is killed, opened twice, its window is closed, it hears nothing, and Windows shuts down), pictures (pasted, dropped,
and from files), chats (what Chrome and Edge get when files are handed over) and files (importing audio and saving notes).

All of that happens on a hidden desktop with a clipboard and a taskbar of its own, so you can go on working. It records silence into
folders of its own, and leaves your recordings and your browser alone. Only "recording" can run next to another part,
because the others share that clipboard.

Needs Python 3.10 with Pillow 10.1 (pip install pillow), a JDK in JAVA_HOME, and Node.js 22 for the browsers.
"""
import base64, contextlib, ctypes, ctypes.wintypes as w, datetime, hashlib, io, json, os, pathlib, re, shutil, struct, subprocess, sys, tempfile, time, wave

from PIL import Image, ImageChops, ImageDraw, ImageStat

ROOT = pathlib.Path(__file__).resolve().parent.parent
APP = ROOT / "desktopApp/build/compose/binaries/main/app/Glaud"
BROWSERS = {"Chrome": r"C:\Program Files\Google\Chrome\Application\chrome.exe", "Edge": r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"}
MORNING = datetime.datetime(2026, 1, 1, 10)  # when the made-up lecture began
LECTURE = "20260101-100000-demo"
SILENCE = base64.b64decode(  # one second of it, as Glaud saves it
    "T2dnUwACAAAAAAAAAAAs6raJAAAAAPjjzwUBE09wdXNIZWFkAQE4AYA+AAAAAABPZ2dTAAAAAAAAAAAAACzqtokBAAAAYoBsuQEVT3B1c1RhZ3MFAAAAR2"
    "xhdWQAAAAAT2dnUwAAgLsAAAAAAAAs6raJAgAAALvZ+ZEyAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwO4//64"
    "//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//"
    "64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//5PZ2dTAAS4vAAAAAAAACzqtokDAAAA33z4ogEDuP/+")

user32, gdi32, kernel32 = (ctypes.WinDLL(name, use_last_error=True) for name in ("user32", "gdi32", "kernel32"))
ANY = ctypes.c_void_p  # handles and pointers, which are longer than the numbers that ctypes assumes
for function, result, arguments in (
    (user32.CreateWindowStationW, ANY, [w.LPCWSTR, w.DWORD, w.DWORD, ANY]), (user32.CreateDesktopW, ANY, [w.LPCWSTR, ANY, ANY, w.DWORD, w.DWORD, ANY]),
    (user32.GetProcessWindowStation, ANY, []), (user32.SetProcessWindowStation, w.BOOL, [ANY]), (user32.GetUserObjectInformationW, w.BOOL, [ANY, ctypes.c_int, ANY, w.DWORD, ANY]),
    (user32.OpenClipboard, w.BOOL, [ANY]), (user32.SetClipboardData, ANY, [w.UINT, ANY]), (user32.GetDC, ANY, [ANY]), (user32.SendMessageW, ANY, [ANY, w.UINT, ANY, ANY]),
    (user32.PostMessageW, w.BOOL, [ANY, w.UINT, ANY, ANY]), (user32.GetWindowTextW, ctypes.c_int, [ANY, w.LPWSTR, ctypes.c_int]), (user32.GetClassNameW, ctypes.c_int, [ANY, w.LPWSTR, ctypes.c_int]),
    (user32.CreateWindowExW, ANY, [w.DWORD, w.LPCWSTR, w.LPCWSTR, w.DWORD] + [ctypes.c_int] * 4 + [ANY] * 4), (user32.DefWindowProcW, ctypes.c_ssize_t, [ANY, w.UINT, ANY, ANY]),
    (user32.IsWindow, w.BOOL, [ANY]), (user32.EnumWindows, w.BOOL, [ANY, ANY]), (user32.EnumChildWindows, w.BOOL, [ANY, ANY, ANY]),
    (gdi32.CreateCompatibleDC, ANY, [ANY]), (gdi32.CreateCompatibleBitmap, ANY, [ANY, ctypes.c_int, ctypes.c_int]), (gdi32.SelectObject, ANY, [ANY, ANY]),
    (gdi32.SetDIBitsToDevice, ctypes.c_int, [ANY, ctypes.c_int, ctypes.c_int, w.DWORD, w.DWORD, ctypes.c_int, ctypes.c_int, w.UINT, w.UINT, ANY, ANY, w.UINT]),
    (kernel32.GlobalAlloc, ANY, [w.UINT, ctypes.c_size_t]), (kernel32.GlobalLock, ANY, [ANY]), (kernel32.GlobalUnlock, w.BOOL, [ANY]), (kernel32.CreateFileW, ANY, [w.LPCWSTR, w.DWORD, w.DWORD, ANY, w.DWORD, w.DWORD, ANY]),
    (kernel32.SetFileTime, w.BOOL, [ANY] * 4), (kernel32.CloseHandle, w.BOOL, [ANY]), (kernel32.WaitForSingleObject, w.DWORD, [ANY, w.DWORD]),
    (kernel32.CreateProcessW, w.BOOL, [ANY, w.LPWSTR, ANY, ANY, w.BOOL, w.DWORD, ANY, ANY, ANY, ANY]), (kernel32.ResumeThread, w.DWORD, [ANY]),
    (kernel32.CreateJobObjectW, ANY, [ANY, ANY]), (kernel32.SetInformationJobObject, w.BOOL, [ANY, ctypes.c_int, ANY, w.DWORD]), (kernel32.AssignProcessToJobObject, w.BOOL, [ANY, ANY]),
    (kernel32.QueryInformationJobObject, w.BOOL, [ANY, ctypes.c_int, ANY, w.DWORD, ANY]), (kernel32.TerminateJobObject, w.BOOL, [ANY, w.UINT]),
    (kernel32.OpenProcess, ANY, [w.DWORD, w.BOOL, w.DWORD]), (kernel32.QueryFullProcessImageNameW, w.BOOL, [ANY, w.DWORD, w.LPWSTR, ANY]), (kernel32.TerminateProcess, w.BOOL, [ANY, w.UINT]),
):
    function.restype, function.argtypes = result, arguments


# --- What runs on the hidden desktop itself: this same file, started with --inside ---

def set_clipboard(how: str, path: str):
    """Copies a picture the way Windows programs do it."""
    picture = Image.open(path).convert("RGBA")

    def memory(data: bytes):
        handle = kernel32.GlobalAlloc(2, len(data))
        ctypes.memmove(kernel32.GlobalLock(handle), data, len(data))
        kernel32.GlobalUnlock(handle)
        return handle

    def dib(with_alpha: bool):
        red, green, blue, alpha = picture.split()
        pixels = Image.merge("RGBA", (blue, green, red, alpha if with_alpha else Image.new("L", picture.size, 0))).transpose(Image.Transpose.FLIP_TOP_BOTTOM).tobytes()
        size = (picture.width, picture.height, 1, 32)
        if not with_alpha:
            return struct.pack("<IiiHHIIiiII", 40, *size, 0, len(pixels), 0, 0, 0, 0) + pixels
        return struct.pack("<IiiHHIIiiII4II36sIIIIIII", 124, *size, 3, len(pixels), 0, 0, 0, 0, 0xFF0000, 0xFF00, 0xFF, 0xFF000000, 0x73524742, b"", 0, 0, 0, 4, 0, 0, 0) + pixels

    def screenshot():
        """Drawn by Windows itself, which leaves the part for transparency at 0."""
        data = ctypes.create_string_buffer(dib(with_alpha=False))
        screen = user32.GetDC(None)
        context, bitmap = gdi32.CreateCompatibleDC(screen), gdi32.CreateCompatibleBitmap(screen, picture.width, picture.height)
        gdi32.SelectObject(context, bitmap)
        assert gdi32.SetDIBitsToDevice(context, 0, 0, picture.width, picture.height, 0, 0, 0, picture.height, ctypes.addressof(data) + 40, ctypes.addressof(data), 0)
        return bitmap

    def text(content: str):
        return memory((content + "\0").encode("utf-16-le"))

    def html():
        page = b'<html><body><!--StartFragment--><img src="https://example.com/board.png"><!--EndFragment--></body></html>'
        head = "Version:0.9\r\nStartHTML:{:010}\r\nEndHTML:{:010}\r\nStartFragment:{:010}\r\nEndFragment:{:010}\r\n"
        start = len(head.format(0, 0, 0, 0))
        return memory(head.format(start, start + len(page), start + page.index(b"<img"), start + page.index(b"<!--End")).encode() + page + b"\0")

    BITMAP, DIB, TEXT, DIB_WITH_ALPHA, PNG, HTML = 2, 8, 13, 17, user32.RegisterClipboardFormatW("PNG"), user32.RegisterClipboardFormatW("HTML Format")
    png = io.BytesIO()
    picture.save(png, "PNG")
    contents = {
        "Print Screen": lambda: [(BITMAP, screenshot())],
        "Snipping Tool": lambda: [(PNG, memory(png.getvalue())), (DIB_WITH_ALPHA, memory(dib(True))), (BITMAP, screenshot())],
        "older programs": lambda: [(DIB, memory(dib(False)))],
        "Chrome": lambda: [(HTML, html()), (PNG, memory(png.getvalue())), (DIB_WITH_ALPHA, memory(dib(True)))],
        "Firefox": lambda: [(HTML, html()), (TEXT, text("https://example.com/board.png")), (DIB_WITH_ALPHA, memory(dib(True)))],
        "a spreadsheet": lambda: [(TEXT, text("Mass\t12 g")), (DIB, memory(dib(False)))],
    }[how]()
    while not user32.OpenClipboard(None):
        time.sleep(0.05)
    user32.EmptyClipboard()
    for kind, handle in contents:
        user32.SetClipboardData(kind, handle)
    user32.CloseClipboard()


def text_of(window, read=user32.GetWindowTextW) -> str:
    buffer = ctypes.create_unicode_buffer(300)
    read(window, buffer, 300)
    return buffer.value


def windows(kind: str, title: str = "", inside=None) -> list:
    """All windows of this kind, which programmers call their class."""
    found = []
    add = ctypes.WINFUNCTYPE(w.BOOL, ANY, ANY)(lambda window, _: found.append(window) or True)
    user32.EnumChildWindows(inside, add, None) if inside else user32.EnumWindows(add, None)
    return [it for it in found if text_of(it, user32.GetClassNameW) == kind and title in text_of(it)]


def answer_dialog(title: str, path: str):
    """Types a path into the file dialog of Windows, and confirms it."""
    dialog = until(lambda: windows("#32770", title), f"the dialog {title!r}")[0]
    time.sleep(0.7)  # it fills itself in
    user32.SendMessageW(windows("Edit", inside=dialog)[0], 0x0C, None, ctypes.cast(ctypes.create_unicode_buffer(path), ANY))
    user32.PostMessageW(dialog, 0x111, 1, None)  # OK
    until(lambda: not user32.IsWindow(dialog), "the dialog to close")


def close():
    """Presses the X of Glaud's window."""
    for window in windows("SunAwtFrame", "Glaud"):
        user32.PostMessageW(window, 0x10, None, None)


def shut_down():
    """Tells every Java program on this desktop what Windows says before it shuts down."""
    for window in windows("SunAwtToolkit"):
        user32.PostMessageW(window, 0x11, None, None)


def taskbar(file: str):
    """Takes the place of the taskbar, which Windows looks for by its name to hand it every notification. Writes them down."""
    def receive(window, message, sender, data):
        if message != 0x4A:
            return user32.DefWindowProcW(window, message, sender, data)
        size, content = struct.unpack("8xI4xQ", ctypes.string_at(data, 24))
        icon = ctypes.string_at(content, size)
        title, text = (icon[at : at + 2 * length].decode("utf-16-le", "replace").split("\0")[0] for at, length in ((812, 64), (296, 256)))
        if icon[20] & 0x10:  # there is a notification, and not only an icon
            with open(file, "a", encoding="utf-8") as notes:
                notes.write(f"{title} | {text}\n")
        return 1

    procedure, name = ctypes.WINFUNCTYPE(ctypes.c_ssize_t, ANY, w.UINT, ANY, ANY)(receive), ctypes.create_unicode_buffer("Shell_TrayWnd")
    user32.RegisterClassW(struct.pack("IQii6Q", 0, ctypes.cast(procedure, ANY).value, 0, 0, 0, 0, 0, 0, 0, ctypes.addressof(name)))
    if not user32.CreateWindowExW(0, name.value, None, 0, 0, 0, 0, 0, None, None, None, None):
        raise ctypes.WinError(ctypes.get_last_error())
    pathlib.Path(file).touch()
    message = w.MSG()
    while user32.GetMessageW(ctypes.byref(message), None, 0, 0) > 0:
        user32.DispatchMessageW(ctypes.byref(message))


# --- The hidden desktop, and Glaud on it ---

def until(found, what: str, seconds: float = 10):
    end = time.time() + seconds
    while not (result := found()):
        if time.time() > end:
            raise TimeoutError(f"Waited in vain for {what}")
        time.sleep(0.1)
    return result


class HiddenDesktop:
    """Windows gives each of its "window stations" a clipboard of its own. Nobody can see or hear what happens there."""

    def __init__(self):
        def name(station):
            buffer = ctypes.create_unicode_buffer(256)
            user32.GetUserObjectInformationW(station, 2, buffer, 512, ctypes.byref(w.DWORD()))
            return buffer.value

        visible = user32.GetProcessWindowStation()
        self.station = user32.CreateWindowStationW(None, 0, 0xF037F, None)
        if not self.station or name(self.station) == name(visible):
            raise ctypes.WinError(ctypes.get_last_error())
        user32.SetProcessWindowStation(self.station)
        desktop = f"glaud-{os.getpid()}"  # not shared with another run, whose Glaud would shut down along with this one
        self.desktop = user32.CreateDesktopW(desktop, None, None, 0, 0xF01FF, None)
        user32.SetProcessWindowStation(visible)
        self.name = f"{name(self.station)}\\{desktop}"

    def run(self, *command: str, seconds: float = 20):
        with contextlib.closing(Program(self, *command)) as program:
            if kernel32.WaitForSingleObject(program.process, int(seconds * 1000)):
                raise TimeoutError(subprocess.list2cmdline(command))

    def inside(self, *command: str):
        self.run(sys.executable, __file__, "--inside", *command)

    def powershell(self, script: str) -> list[str]:
        with tempfile.TemporaryDirectory() as folder:
            out = os.path.join(folder, "out.txt")
            code = f"$ProgressPreference='SilentlyContinue'; & {{ {script} }} | Out-File -Encoding utf8 '{out}'"
            self.run("powershell", "-NoProfile", "-STA", "-EncodedCommand", base64.b64encode(code.encode("utf-16-le")).decode())
            return [line for line in open(out, encoding="utf-8-sig").read().splitlines() if line.strip()]


class Program:
    """A program on the hidden desktop, with everything that it starts in turn. None of it outlives this script."""

    def __init__(self, desktop: HiddenDesktop, *command: str, **environment: str):
        self.job = kernel32.CreateJobObjectW(None, None)
        limits = ctypes.create_string_buffer(144)
        struct.pack_into("<I", limits, 16, 0x2000)  # ends when nobody holds on to it any more
        kernel32.SetInformationJobObject(self.job, 9, limits, 144)
        startup = ctypes.create_string_buffer(104)  # of which only the size and the desktop are needed
        name = ctypes.create_unicode_buffer(desktop.name)
        struct.pack_into("<I", startup, 0, 104)
        struct.pack_into("<Q", startup, 16, ctypes.addressof(name))
        everything = sorted({**os.environ, **environment}.items(), key=lambda pair: pair[0].upper())
        block = ctypes.create_unicode_buffer("".join(f"{key}={value}\0" for key, value in everything) + "\0")
        started = (ctypes.c_uint64 * 3)()  # process, thread, and their numbers
        if not kernel32.CreateProcessW(None, ctypes.create_unicode_buffer(subprocess.list2cmdline(command)), None, None, False, 0x08000404, block, None, startup, started):
            raise ctypes.WinError(ctypes.get_last_error())
        self.process = started[0]
        if not kernel32.AssignProcessToJobObject(self.job, self.process):
            raise ctypes.WinError(ctypes.get_last_error())
        kernel32.ResumeThread(started[1])

    def running(self, name: str = "") -> set[int]:
        """The numbers of all programs with this name."""
        numbers = (ctypes.c_uint64 * 1000)()
        kernel32.QueryInformationJobObject(self.job, 3, numbers, ctypes.sizeof(numbers), None)
        found = set()
        for number in numbers[1 : 1 + (numbers[0] >> 32)]:
            process, path = kernel32.OpenProcess(0x1000, False, number), ctypes.create_unicode_buffer(500)
            if process and kernel32.QueryFullProcessImageNameW(process, 0, path, ctypes.byref(w.DWORD(500))) and path.value.endswith(name):
                found.add(number)
            kernel32.CloseHandle(process)
        return found

    def load(self, seconds: float) -> float:
        """How much of one processor core all of it uses."""
        def used():
            times = (ctypes.c_uint64 * 6)()
            kernel32.QueryInformationJobObject(self.job, 1, times, ctypes.sizeof(times), None)
            return (times[0] + times[1]) / 10**7

        before = used()
        time.sleep(seconds)
        return (used() - before) / seconds

    def crash(self, name: str):
        """Without any warning, and only the programs with this name."""
        for process in [kernel32.OpenProcess(1, False, number) for number in self.running(name)]:
            kernel32.TerminateProcess(process, 1)
            kernel32.CloseHandle(process)

    def close(self):
        kernel32.TerminateJobObject(self.job, 1)
        kernel32.CloseHandle(self.job)


class Glaud:
    """The packaged app, with a folder of its own. Driver.java presses its buttons."""

    def __init__(self, desktop: HiddenDesktop, driver: pathlib.Path, folder: pathlib.Path):
        self.desktop, self.home, self.folder = desktop, folder / "home", folder
        self.home.mkdir(parents=True)
        self.options = f"-Dglaud.home={self.home} -Dglaud.fakeMicrophone=1 -Dskiko.renderApi=SOFTWARE -javaagent:{driver}={self.home}"
        self.program, self.asked = None, 0
        self.notes = folder / "notifications"

    def __enter__(self):
        self.taskbar = Program(self.desktop, sys.executable, __file__, "--inside", "taskbar", str(self.notes))
        until(self.notes.exists, "the pretend taskbar")
        return self

    def __exit__(self, *_):
        for program in filter(None, (self.program, self.taskbar)):
            program.close()

    def notifications(self) -> list[str]:
        """What Windows would have shown until now, as "title | text"."""
        return self.notes.read_text(encoding="utf-8").splitlines()

    def add(self, name: str, title: str, **details) -> pathlib.Path:
        folder = self.home / "recordings" / name
        folder.mkdir(parents=True)
        (folder / "audio.opus").write_bytes(SILENCE)
        (folder / "recording.json").write_text(json.dumps({"id": name, "title": title, "kind": "Class", "createdAtMs": int(MORNING.timestamp() * 1000), **details}))
        return folder

    def add_lecture(self):
        """Ten minutes, as far as Glaud knows."""
        words = [{"startMs": i * 60_000, "endMs": i * 60_000 + 50_000, "text": f"This is minute {i} of the lecture.", "speaker": 0} for i in range(10)]
        (self.add(LECTURE, "Physics: E=mc² / Part 1?", durationMs=600_000) / "transcript.json").write_text(json.dumps({"segments": words, "speakers": [{"id": 0}]}))

    def launch(self) -> Program:
        return Program(self.desktop, str(APP / "Glaud.exe"), JAVA_TOOL_OPTIONS=self.options)

    def start(self):
        self.program = self.launch()
        until(self.is_open, "the window", 40)
        self.do("nobrowser")

    def is_open(self) -> bool:
        with contextlib.suppress(RuntimeError, TimeoutError):
            return bool(self.do("says", 2))
        return False

    def log(self) -> str:
        with contextlib.suppress(FileNotFoundError):
            return (self.home / "driver.log").read_text(encoding="utf-8")
        return ""

    def do(self, command: str, seconds: float = 15) -> list[str]:
        """Returns what the driver wrote about it. It answers every command, one after the other."""
        def answers():
            return re.split(r"^(done|failed: .*)$", self.log(), flags=re.M)

        self.asked += 1
        with open(self.home / "commands", "a", encoding="utf-8") as commands:
            commands.write(command + "\n")
        until(lambda: len(answers()) > 2 * self.asked, f"an answer to {command!r}", seconds)
        text, end = answers()[2 * self.asked - 2 : 2 * self.asked]
        if end != "done":
            raise RuntimeError(f"{command}: {end}")
        return [line.strip() for line in text.strip().splitlines()[1:]]

    def answer(self, button: str, title: str, path: pathlib.Path):
        """Presses a button that opens a dialog, and fills that in."""
        with contextlib.suppress(TimeoutError):  # the button waits for the dialog
            self.do("click " + button, 0.5)
        self.desktop.inside("dialog", title, str(path))

    def says(self, text: str, seconds: float = 10):
        return until(lambda: any(text in line for line in self.do("says")), f"{text!r} in the window", seconds)

    def details(self, name: str) -> dict:
        def read():
            with contextlib.suppress(OSError):  # it is being replaced at this moment
                return (self.home / "recordings" / name / "recording.json").read_text(encoding="utf-8")

        return json.loads(until(read, "the details of the recording"))

    def pictures(self, name: str) -> list[dict]:
        return self.details(name).get("pictures", [])


# --- Pictures ---

def draw(path: str, text: str, transparent=False, taken=None, created=None, changed=None) -> str:
    """[taken] is what a camera writes into the picture. The other two are what Windows keeps about the file."""
    picture = Image.new("RGBA", (800, 500), (0, 0, 0, 0) if transparent else (250, 250, 245, 255))
    ImageDraw.Draw(picture).text((40, 200), text, fill=(20, 20, 60, 255), font_size=60)
    exif = Image.Exif()
    if taken:
        exif.get_ifd(0x8769)[0x9003] = taken.strftime("%Y:%m:%d %H:%M:%S")
    picture.save(path, exif=exif) if path.endswith(".png") else picture.convert("RGB").save(path, exif=exif)

    def file_time(time_):
        if time_ is None:
            return None
        ticks = int((time_.timestamp() + 11_644_473_600) * 10**7)
        return ctypes.byref(w.FILETIME(ticks & 0xFFFFFFFF, ticks >> 32))

    handle = kernel32.CreateFileW(path, 0x100, 7, None, 3, 0, None)
    kernel32.SetFileTime(handle, file_time(created), None, file_time(changed))
    kernel32.CloseHandle(handle)
    return path


def looks_like(saved: pathlib.Path, original: str) -> bool:
    """Whatever is transparent has to be white by now, because a chat app may show it on black."""
    def on(color, path):
        picture = Image.open(path).convert("RGBA")
        result = Image.new("RGBA", picture.size, color)
        result.alpha_composite(picture)
        return result.convert("RGB")
    difference = ImageStat.Stat(ImageChops.difference(on("black", saved), on("white", original))).mean
    return sum(difference) / 3 < 3


# --- The checks ---

failures = 0


def check(what: str, passes) -> bool:
    global failures
    try:
        problem = None if passes() else ""
    except Exception as error:
        problem = f"{type(error).__name__}: {error}"
    print(f"  ok    {what}" if problem is None else f"  FAIL  {what}\n        {problem}", flush=True)
    failures += problem is not None
    return problem is None


def recording(glaud: Glaud):
    print("Recording silence")
    name = "20260101-120000-test"
    sound = glaud.add(name, "Test") / "audio.opus"
    marker = glaud.home / "active"
    marker.write_text(name)  # as if Glaud had died while recording it

    def grows(seconds):
        before = sound.stat().st_size
        return until(lambda: sound.stat().st_size > before + 400, "more sound in the file", seconds)

    def closes():
        glaud.desktop.inside("close")
        return until(lambda: not glaud.is_open(), "the window to close")

    def shown() -> int:
        """The time in the window, in seconds."""
        return next(int(time_[1]) * 60 + int(time_[2]) for line in glaud.do("says") if (time_ := re.fullmatch(r"(\d+):(\d\d)", line)))

    def goes_on():
        """Nothing in a closed window moves. Once it is open again, everything has to."""
        before, began = shown(), time.monotonic()
        closes()
        time.sleep(4)
        (glaud.home / ".show").touch()
        until(glaud.is_open, "the window")
        seen = []
        while time.monotonic() - began < 12:
            seen.append((shown(), before + time.monotonic() - began))
        late = [f"{has} instead of {should:.1f}" for has, should in seen if not -2.5 < has - should < 1.5]
        every_second = set(range(seen[0][0], seen[-1][0] + 1)) == {has for has, _ in seen}
        if late or not every_second:
            raise AssertionError(f"{late or [has for has, _ in seen]}")
        return True

    def shuts_down():
        glaud.desktop.inside("shut down")
        return until(lambda: not glaud.program.running("Glaud.exe"), "the end", 15)

    def notifies(text, seconds=10):
        """Only what came since the crash counts."""
        return until(lambda: any(text in it for it in glaud.notifications()[before_crash:]), f"the notification {text!r}", seconds)

    glaud.program = glaud.launch()
    if not check("continues a recording that was cut off", lambda: grows(30)):
        return
    check("shows that to whoever opened it", lambda: until(glaud.is_open, "the window", 30))
    check("goes on in its window after that was closed", goes_on)
    first, before_crash = glaud.program.running("Glaud.exe"), len(glaud.notifications())
    glaud.program.crash("Glaud.exe")
    check("starts again after a crash, and goes on", lambda: until(lambda: glaud.program.running("Glaud.exe") - first, "a new Glaud") and grows(20))
    check("says so in a notification", lambda: notifies("Glaud had to restart"))
    check("but without a window, because nobody opened it", lambda: not any(glaud.is_open() for _ in range(3)))
    running = glaud.program.running("Glaud.exe")
    with contextlib.closing(glaud.launch()) as second:
        check("opening it twice leaves only one", lambda: until(lambda: not second.running(), "the second one to end", 20) and glaud.program.running("Glaud.exe") == running and grows(10))
    check("closes its window, which that opened", closes)
    loads = [glaud.program.load(5)]
    while loads[-1] >= 0.05 and len(loads) < 10:  # it takes more until Java has warmed up, which is slow next to a game
        loads.append(glaud.program.load(5))
    load = loads[-1]
    check(f"is light in the background, with {load:.1%} of one processor core", lambda: load < 0.05)
    check("warns that no sound is coming in", lambda: notifies("No sound is coming in", 30))
    if check("ends when Windows shuts down", shuts_down):
        check("finishes the recording first", lambda: not marker.exists() and glaud.details(name)["durationMs"] > 5000)
        time.sleep(2)
        check("and stays closed", lambda: not glaud.program.running())
    check("had no errors", lambda: not (glaud.home / "errors.txt").exists())


def pictures(glaud: Glaud):
    glaud.add_lecture()
    glaud.start()
    pasting(glaud, str(glaud.folder))
    adding_files(glaud, str(glaud.folder))


def pasting(glaud: Glaud, folder: str):
    print("Pictures while recording")
    glaud.do("click Record")
    glaud.says("Stop")
    began = time.time()
    name = next(it.name for it in (glaud.home / "recordings").iterdir() if it.name != LECTURE)

    def arrives(how, path):
        glaud.desktop.inside("clipboard", how, path)
        known = glaud.pictures(name)
        glaud.do("key V")
        now = time.time() - began
        until(lambda: len(glaud.pictures(name)) > len(known), "the picture", 5)
        new = next(it for it in glaud.pictures(name) if it not in known)
        if abs(new["atMs"] / 1000 - now) > 3:
            raise AssertionError(f"is at {new['atMs'] / 1000} s, and not at {now:.0f} s")
        return looks_like(glaud.home / "recordings" / name / "pictures" / new["file"], path)

    for how in ("Print Screen", "Snipping Tool", "older programs", "Chrome", "Firefox"):
        check(f"from {how}", lambda: arrives(how, draw(os.path.join(folder, f"{how}.png"), how)))
    check("a formula on nothing ends up on white", lambda: arrives("Snipping Tool", draw(os.path.join(folder, "formula.png"), "E = mc²", transparent=True)))
    known = len(glaud.pictures(name))
    glaud.desktop.inside("clipboard", "a spreadsheet", os.path.join(folder, "Print Screen.png"))
    glaud.do("key V")
    time.sleep(1)
    check("a table from a spreadsheet stays text", lambda: len(glaud.pictures(name)) == known)
    glaud.desktop.powershell("Set-Clipboard 'Chemistry 5.111'")
    for command in ("click Class, ", "key A", "key V", "click Save"):  # a tap on its name, such as "Class, Fri 25 Dec, 13:50"
        glaud.do(command)
        time.sleep(0.3)
    check("text can still be pasted into a field", lambda: until(lambda: glaud.details(name)["title"] == "Chemistry 5.111", "the new name", 3))
    glaud.do("click Stop")
    check("stops and saves everything", lambda: until(lambda: glaud.details(name).get("durationMs", 0) > (time.time() - began - 4) * 1000, "the length", 10))


def adding_files(glaud: Glaud, folder: str):
    print("Files with pictures, from the time of an earlier lecture")
    glaud.do("click Physics")
    now = datetime.datetime.now()

    def at(seconds):
        return MORNING + datetime.timedelta(seconds=seconds)

    def file(kind, name):
        os.makedirs(os.path.join(folder, kind))
        return os.path.join(folder, kind, name)

    def paste(*paths):
        glaud.desktop.powershell("Set-Clipboard -LiteralPath " + ",".join(f"'{it}'" for it in paths))
        glaud.do("key V")

    def goes_to(seconds, act):
        known = glaud.pictures(LECTURE)
        act()
        until(lambda: len(glaud.pictures(LECTURE)) > len(known), "the picture", 5)
        places = [it["atMs"] // 1000 for it in glaud.pictures(LECTURE) if it not in known]
        if places != [seconds]:
            raise AssertionError(f"is at {places} s, and not at {seconds} s")
        return True

    camera = draw(file("camera", "IMG_1.jpg"), "Camera", taken=at(125))
    check("by what the camera wrote", lambda: goes_to(125, lambda: paste(camera)))
    named = draw(file("named", "Screenshot 2026-01-01 100330.png"), "Named")
    check("by the name of a screenshot", lambda: goes_to(210, lambda: paste(named)))
    copied = draw(file("copied", "board.png"), "Copied", created=now, changed=at(240))
    check("a copy, whose time of creation is new", lambda: goes_to(240, lambda: paste(copied)))
    edited = draw(file("edited", "edited.png"), "Edited", created=at(300), changed=now)
    check("one that was edited later", lambda: goes_to(300, lambda: paste(edited)))
    dropped = draw(file("Schéma 图", "Schéma – 图 1.png"), "Dropped", changed=at(360))
    check("dropped, with letters like é and 图 in its name", lambda: goes_to(360, lambda: glaud.do("drop " + os.path.dirname(dropped))))
    explorer = draw(file("explorer", "clip.png"), "Explorer", changed=at(420))
    glaud.desktop.powershell(f"Set-Clipboard -LiteralPath '{explorer}'")
    check("dropped the way the Explorer does it", lambda: goes_to(420, lambda: glaud.do("drop")))
    known = len(glaud.pictures(LECTURE))
    paste(*(draw(file(f"many {i}", f"{i}.png"), f"Number {i}", changed=at(480 + i * 10)) for i in range(4)))
    check("four at once", lambda: until(lambda: len(glaud.pictures(LECTURE)) == known + 4, "all four", 6))


def with_pictures(glaud: Glaud):
    """Opens the lecture, with two pictures in it."""
    glaud.add_lecture()
    glaud.start()
    glaud.do("click Physics")
    (glaud.folder / "pictures").mkdir()
    for minute in (2, 5):
        draw(str(glaud.folder / "pictures" / f"{minute}.png"), f"Minute {minute}", changed=MORNING + datetime.timedelta(minutes=minute))
    glaud.do(f"drop {glaud.folder / 'pictures'}")
    until(lambda: len(glaud.pictures(LECTURE)) == 2, "both pictures")


def chats(glaud: Glaud):
    print("Handing over to chat apps")
    with_pictures(glaud)
    page = glaud.folder / "page.html"
    page.write_text(PAGE, encoding="utf-8")
    running = {}
    for name, program in BROWSERS.items():
        if os.path.exists(program) and shutil.which("node"):
            running[name] = Program(
                glaud.desktop, program, f"--user-data-dir={glaud.folder / name}", "--remote-debugging-port=0", "--no-first-run", "--no-default-browser-check", "--disable-gpu", "--disable-sync",
                "--disable-background-networking", "--disable-component-update", "--disable-extensions", "--mute-audio", page.as_uri())
        else:
            print(f"  skipped: {name}, which needs the browser and Node.js")

    def arrives(browser, files):
        node = subprocess.run(["node", "--input-type=module", "-", str(glaud.folder / browser)], input=PASTE, capture_output=True, text=True, encoding="utf-8", timeout=30)
        if not node.stdout:  # it can crash on its way out, when everything is done
            raise RuntimeError(node.stderr.strip().splitlines()[-1])
        return {it["name"]: it["sum"] for it in json.loads(node.stdout)} == {os.path.basename(it): hashlib.sha256(open(it, "rb").read()).hexdigest() for it in files}

    try:
        for button, count in (("Summarize in Gemini", 3), ("Copy as one file", 1), ("Send audio to Gemini", 4)):
            glaud.desktop.powershell("Set-Clipboard 'nothing yet'")
            glaud.do("click " + button)
            files = []
            check(f"{button} copies {count} file{'s' * (count > 1)}", lambda: until(lambda: files or files.extend(glaud.desktop.powershell(COPIED_FILES)), "files", 25) is None or len(files) == count)
            for browser in running:
                check(f"   which arrive whole in {browser}", lambda: arrives(browser, files))
    finally:
        for browser in running.values():
            browser.close()
    glaud.program.close()
    check("they are still there after Glaud has ended", lambda: len(glaud.desktop.powershell(COPIED_FILES)) == 4 and all(map(os.path.exists, glaud.desktop.powershell(COPIED_FILES))))


def files(glaud: Glaud):
    print("Files, with the dialogs of Windows")
    with_pictures(glaud)
    sound = glaud.folder / "Schéma 图.wav"
    with wave.open(str(sound), "wb") as out:  # ten seconds of silence
        out.setnchannels(2)
        out.setsampwidth(2)
        out.setframerate(44_100)
        out.writeframes(bytes(4 * 441_000))

    def new_one(act) -> dict:
        known = set(os.listdir(glaud.home / "recordings"))
        act()
        new = until(lambda: set(os.listdir(glaud.home / "recordings")) - known, "the recording").pop()
        until(lambda: glaud.details(new).get("durationMs"), "its length")
        return glaud.details(new)

    def imports(file):
        new = new_one(lambda: glaud.answer("Import audio", "Import audio", file))
        return abs(new["durationMs"] - 10_000) < 100 and new["title"] == file.stem

    check("imports a WAV file", lambda: imports(sound))
    if shutil.which("ffmpeg"):
        phone = sound.with_suffix(".m4a")
        subprocess.run(["ffmpeg", "-v", "error", "-i", str(sound), str(phone)], check=True)
        check("imports an M4A file", lambda: imports(phone))
    else:
        print("  skipped: M4A files, which need ffmpeg")

    def saves():
        target = glaud.folder / "notes" / "Physics.md"
        target.parent.mkdir()
        glaud.answer("Export notes", "Save notes", target)
        text = target.parent / "Physics" / "Physics.md"
        until(text.exists, "the notes")
        links = re.findall(r"!\[[^\]]*]\(<?([^)>]+)>?\)", text.read_text(encoding="utf-8"))
        return len(links) == 2 and all((text.parent / it).exists() for it in links)

    check("saves notes as a folder with the text and its pictures", saves)

    def combines():
        """A minute after the lecture, a tablet goes on. The name of its file says when that was."""
        tablet = glaud.folder / "20260101-101100-tabl.ogg"
        tablet.write_bytes(SILENCE)
        new_one(lambda: glaud.answer("Import audio", "Import audio", tablet))
        glaud.do("click Combine with another one")
        glaud.do("click 01:00 after this one")
        glaud.says("01:00 between them was not recorded.")
        both = new_one(lambda: glaud.do("last Combine"))
        until(lambda: len(os.listdir(glaud.home / "trash")) == 2, "both in the bin")
        # The lecture says that it is ten minutes long, but has one second of sound. In the end, only the sound counts.
        return [it["lostMs"] for it in both["gaps"]] == [659_000] and len(both["pictures"]) == 2 and both["title"].startswith("Physics")

    check("makes one recording out of two, one of them from another device", combines)


COPIED_FILES = "Get-Clipboard -Format FileDropList | % { $_.FullName }"
PAGE = """<!doctype html><meta charset="utf-8"><title>paste here</title><textarea id="field"></textarea><script>
document.addEventListener('paste', async event => {
    const files = [...event.clipboardData.files]
    window.got = await Promise.all(files.map(async file => {
        const sum = await crypto.subtle.digest('SHA-256', await file.arrayBuffer())
        return { name: file.name, sum: [...new Uint8Array(sum)].map(it => it.toString(16).padStart(2, '0')).join('') }
    }))
})
</script>"""

# Presses Ctrl+V in the page above, through the port that browsers have for this.
PASTE = """
import fs from 'node:fs'
const wait = async look => { for (let i = 0; i < 100; i++) { try { const found = await look(); if (found) return found } catch {} await new Promise(done => setTimeout(done, 100)) } throw 'nothing' }
const port = await wait(() => fs.readFileSync(process.argv[2] + '/DevToolsActivePort', 'utf8').split('\\n')[0])
const page = await wait(async () => (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find(it => it.title === 'paste here'))
const socket = new WebSocket(page.webSocketDebuggerUrl)
await new Promise(open => socket.onopen = open)
const answers = new Map()
socket.onmessage = message => { const { id, result } = JSON.parse(message.data); answers.get(id)?.(result) }
const send = (method, params = {}) => new Promise(done => { answers.set(answers.size, done); socket.send(JSON.stringify({ id: answers.size - 1, method, params })) })
const run = async expression => (await send('Runtime.evaluate', { expression, returnByValue: true })).result.value
await send('Page.bringToFront')
await run("window.got = undefined; document.getElementById('field').focus()")
await send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: 'v', code: 'KeyV', modifiers: 2, windowsVirtualKeyCode: 86, commands: ['paste'] })
console.log(JSON.stringify(await wait(() => run('window.got'))))
process.exit()
"""


def build():
    print("Building. The first time takes a while.", flush=True)
    for what, tasks in (("tests pass", ["jvmTest", ":desktopApp:test"]), ("the app builds", [":desktopApp:createDistributable"])):
        if not check(what, lambda: subprocess.run([str(ROOT / "gradlew.bat"), "--quiet", *tasks], cwd=ROOT).returncode == 0) and "builds" in what:
            sys.exit(1)


def build_driver(folder: pathlib.Path) -> pathlib.Path:
    java = os.path.join(os.environ["JAVA_HOME"], "bin") if "JAVA_HOME" in os.environ else ""
    (folder / "manifest").write_text("Premain-Class: Driver\nCan-Redefine-Classes: true\n")
    subprocess.run([os.path.join(java, "javac"), "-d", str(folder / "classes"), str(ROOT / "scripts/drive/Driver.java")], check=True)
    subprocess.run([os.path.join(java, "jar"), "cfm", str(folder / "driver.jar"), str(folder / "manifest"), "-C", str(folder / "classes"), "."], check=True)
    return folder / "driver.jar"


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    parts = {it.__name__: it for it in (recording, pictures, chats, files)}
    chosen = sys.argv[1:]
    if unknown := set(chosen) - set(parts):
        sys.exit(f"There is no part called {', '.join(unknown)}")
    if not chosen:
        build()
    desktop = HiddenDesktop()
    with tempfile.TemporaryDirectory(prefix="glaud-check-", ignore_cleanup_errors=True) as folder:
        driver = build_driver(pathlib.Path(folder))
        for name in chosen or parts:
            with Glaud(desktop, driver, pathlib.Path(folder, name)) as glaud:
                check(f"{name} could be checked to the end", lambda: parts[name](glaud) or True)
            time.sleep(0.5)  # until Windows lets go of the files
    print("\nAll good" if not failures else f"\n{failures} failed")
    sys.exit(bool(failures))


if __name__ == "__main__":
    if sys.argv[1:2] == ["--inside"]:
        {"clipboard": set_clipboard, "dialog": answer_dialog, "close": close, "shut down": shut_down, "taskbar": taskbar}[sys.argv[2]](*sys.argv[3:])
    else:
        main()
