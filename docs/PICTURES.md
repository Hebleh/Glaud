# Pictures, names and chat apps

How photos and screenshots find their place in a recording, how files get their names, and what each chat app receives.

## Adding a picture

| Where | How |
|---|---|
| Phone | **Take photo** while recording. **Add pictures** from the gallery. **Paste picture**, which shows up when there is one on the clipboard. Or share it to Glaud from the gallery or right after a screenshot |
| Computer | Cmd+V or Ctrl+V, drop it on the window, or **Add pictures** |

Glaud finds the recording and the moment by itself, during a recording and long afterwards, and says where the picture went. Tap a picture to see it large, play the sound from there, move it or remove it.

**Take photo** opens the phone's own camera app. It takes the best pictures of a distant board, and nothing that goes wrong in it can reach the recording. Taking photos leaves the microphone alone. **Filming does not:** Android gives the microphone to the camera while it films, Glaud says so, and notes the gap.

## How a picture finds its place

**First, when was it taken?** The first of these that is there counts:

1. What the camera wrote into the picture (EXIF, then XMP), in JPEG, PNG, WebP and HEIC. If the camera did not note a time zone, it is the one of this device.
2. The date and time in its name, such as `Screenshot 2026-12-25 at 2.05.33 PM.png` or `IMG_20261225_140533.jpg`.
3. When the file was made, according to the gallery or the computer. On a computer that is the earlier of the times of creation and change, because Windows gives a copied file a new time of creation.

**Then, what was being recorded?** Every recording notes what the clock said when it began, and again after every pause and gap. So a photo from the middle of a pause lands where the pause was, unless another recording was running then. In this order:

1. The running recording, if the picture was taken since it began.
2. The recording that is open on the screen, if it was running at that time.
3. Any other recording that was running at that time.
4. If nothing was running then, or nobody knows when the picture was taken: the running recording at this moment, the open one, or one that began or ended less than 15 minutes away. Glaud adds that this is a guess.
5. Otherwise the picture is not added, and Glaud says what to do.

The same picture is never added twice.

**What is kept.** Pictures get smaller, to at most 2,560 points on the longer side, which is enough to read a whiteboard from the last row. Small PNG files stay PNG, because screenshots of text would get blurry. Transparent pictures, such as a copied formula, are put on white, or a chat app with a dark background would show black on black. Everything hidden in a picture is removed, such as the place where it was taken. The phone also puts photos taken with Glaud into the gallery in full size, under `Pictures/Glaud`, unless the copies are turned off in the settings.

## Names

A new recording is called `Class, Fri 25 Dec, 13:50`. The pencil next to it changes that, also while it records. Whoever shares it without a name is asked **Which class is this?** first, and can skip that. Names used before are one tap away, starting with those from the same time of the week, because the same class usually comes back then.

**Names and terms** can be typed right below the name, such as "Siobhan Nguyen, exergonic". Glaud listens for them, and tells whatever writes the summary how they are spelled, see [PLAN.md](PLAN.md#names-and-terms). They come along with the name: the next recording that is called the same has them as well. If the transcript is there already, **Transcribe again** below it uses the new ones, and the old transcript stays until the new one is done.

Files are called after the recording, with its date: `Biology 101, 25 Dec 2026.txt`. A longer name than 60 characters is cut there, because Windows refuses paths that are too long. Pictures say where they belong: `Picture 2 at 08.18.jpg`.

## What a chat app is told

The transcript has a line wherever a picture belongs, and the instructions say what those lines mean:

```text
[08:16] I have here several specimens of these candles.
[08:18] (Picture 2)
[08:39] We must not take up more time about the mere manufacture
```

Models on the device get the same lines, but cannot see the pictures. They tend to leave them out of the summary, so Glaud adds the missing ones at its end, each with its time and what was being said.

## What each chat app gets

| On the phone | Gemini | ChatGPT | Claude |
|---|---|---|---|
| **Summarize in …** | The text, in the text box | The same. As a text file above 80,000 bytes | The same. As a text file above 200,000 bytes |
| **Summarize in …**, with pictures | One PDF, each picture right below its line | Text file, pictures and a short message | Text file, pictures and a short message |
| **Send audio** | The sound. The instructions are on the clipboard | Sound, pictures and instructions | Sound, pictures and instructions |
| **Share as one file** | A text file, or a PDF if there are pictures. The phone asks for the app | | |

On a computer the chat apps are websites, so everything goes through the clipboard: text without pictures, or else a text file with the pictures, or the sound with `Instructions.txt` and the pictures. Copied files stay for at least an hour, because the browser may still be uploading them. **Copy as one file** has no pictures there, because the library that draws the computer app cannot make PDFs.

With more than 9 pictures (5 next to sound), several share a file, and the name of the file says which. If a single one is left over, it gets a file of its own.

### What the apps really do

Tried on a OnePlus with Android 17 on 25 December 2026, with a made-up lecture, up to the Send button. Apps change, so try again before relying on it.

- **Gemini** keeps the pictures and drops every other file, without a word. It also drops text that comes along with files. A single file of any kind works, and so does text alone, also 196,000 characters of it.
- **ChatGPT** takes files, pictures and text together. It takes a message of 120,000 characters, and refuses 140,000 with "Your message is too long". An upload failed once with "There is a problem with your request" and worked half an hour later.
- **Claude** takes everything together, also 196,000 characters.
- **The paste button of Google's keyboard cuts off everything after 20,000 characters**, without a word. The instructions are at the end, so they were gone. That is why the phone hands the text over directly, and only copies it if the app is not installed.
- **Each of them opens in a window of its own**, so that Glaud's icon always brings back Glaud. ChatGPT and Claude keep what is ready to be sent when someone leaves them. Gemini starts over when it is opened from its icon.
- **Android makes PDFs with pictures very large**, because it stores every pixel: 50 MB for 45 photos, although they had been made smaller. Glaud puts JPEGs in their place. That makes 15 MB, and the pictures are sharper. If a later version of Android builds its PDFs in another way, Glaud goes back to the large ones.
- **PDFs need the right font.** With the phone maker's own, 276 of 5,766 words had a space inside when the text was read back out of the file. With Android's font, and without joined letters, it is none.
- **macOS loses copied files.** When several files are copied by a program that ends right away, often only the first one or two arrive. Glaud therefore keeps that program running until another one has seen all of them.

## Known limits

- **Through the relay**, nobody learns whether a picture got lost. It is sent again as soon as the phone reaches the computer itself. The transcript never waits for it, and what is exported there until then goes without it.
- **HEIC**, the format of iPhones, cannot be read on Windows.
- **A picture that is copied without its file**, such as from a web page, has no time. It goes to the current moment of a running recording, or to where the player is.
- **A wrong clock** on a camera puts its pictures in the wrong place. They can be moved.

## In the code

Folders are parts of `shared`, see [STRUCTURE.md](STRUCTURE.md).

| Part | Where |
|---|---|
| When a picture was taken | `picture/PictureTime.kt` |
| Where it belongs | `picture/PicturePlacer.kt`, and `positionOf` in `data/Picture.kt` |
| Clock times during a recording | `noteClock` in `recording/RecordingEngine.kt` |
| Making pictures smaller, and several into one | `picture/Pictures.kt`, with a part for each system |
| JPEGs in place of Android's own pictures in a PDF | `picture/Pdf.kt` |
| Names | `store/Names.kt` and `ui/Naming.kt` |
| What the chat apps are told | `prompt/SummaryPrompt.kt` |
| What each app gets on the phone | `Phone.kt`, and `OneFile.kt` for the PDF |
| What each app gets on a computer | `DesktopChat.kt`, with `copyOnMac` for the clipboard of a Mac |
| Between devices | `Sender.kt` and `SyncClient.kt`, `Receiver.kt` and `SyncServer.kt` |
| Pictures that a local model left out | `withPictures` in `Summarizer.kt` in `localModels` |
