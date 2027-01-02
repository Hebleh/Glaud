# When a recording drops

What Glaud does when a recording stops although nobody pressed **Stop**, and how you still get one complete recording with one transcript.

## In short

- **Everything up to then is kept.** Glaud writes the sound to the storage as it comes in, and makes sure every five seconds that it has really arrived there.
- **It goes on by itself** if the device allows that. If not, it asks for a tap, also on the lock screen.
- **If you cannot wait for that, press Record on another device.** Afterwards, **Combine with another one** makes one recording out of both, notes what is missing in between, and asks what you missed there.

## What happens when

| What happens | What is missing | What Glaud does |
|---|---|---|
| Glaud crashes, or the phone closes it | About 2 seconds | Goes on by itself. If Android does not allow that, it asks for a tap, and again every few minutes |
| The phone restarts, or its battery dies | Up to 5 seconds before that, and the time until you tap | Asks for a tap once the phone has started |
| A computer loses its power | Up to 5 seconds before that, and the time until Glaud is opened | Goes on when it is opened |
| The storage is full | What comes after that | Gives up a reserve of its own first, then it stops and says so |
| A call or another app takes the microphone | As long as that takes | Goes on afterwards |
| The microphone is unplugged or fails | A few seconds | Takes another one, or tries again |
| Somebody uses **Force stop** in Android's settings | The time until Glaud is opened | Goes on when it is opened |
| The lid of a laptop is closed | As long as it is closed | Goes on when it is opened |

After 15 minutes, Glaud no longer goes on by itself, because the class may be over. It then says **A recording was cut short**, and writes the transcript of what it has. **Continue recording** still works, and so does combining it with another one.

Whatever is missing is noted in the transcript, such as **(05:00 not recorded here)**, and the chat app is told about it too. Tap **What was missed?** next to it to write that down. The summary then has it in the right place.

## Going on with another device

1. **Press Record on the other device at once.** Do not wait for the first one. If both are running for a while, nothing is missing at all.
2. **Bring both to one device.** If they are paired with the same computer, they are both there already. If not, open one of them, tap **Combine with another one** and then **Send this one**. Open it on the other device with **Import audio**. The name of the file says when it was made, so leave it as it is.
3. **Open one of them and choose Combine with another one.** The list begins with the one that is nearest in time. Glaud shows how much is missing between the two, and there is a field for what you missed.
4. **Combine.** You get one recording, and then one transcript of everything.

It also works with more than two: combine the result with the next one.

## How it puts them together

- **The clock decides what goes where.** Each recording knows when it began, and when it went on after a pause or a gap.
- **Whatever both have comes from the one you opened.** The other one fills its holes. So open the one that sounds better.
- **Where one takes over from the other, five seconds are there twice**, because the clocks of two devices are never exactly the same. So a few words can be there twice. That is better than losing them.
- **Notes, marks, pictures, names of speakers and the folder** come from both.
- **Pauses stay pauses.** They are not noted as missing.
- **The sound is copied as it is**, without making it worse. Only the transcript evens out the volume, and it begins anew where the other device takes over.
- **The two originals** stay under **Recently deleted** for 30 days. If anything goes wrong, they stay in the list.
- **An audio file from another app** says nothing about its time. Glaud then asks which of the two comes first, and notes that an unknown time is missing between them.

## Measured

On 1 January 2027, on a OnePlus 15, on an emulated phone, on a Mac and with public recordings. **Nobody has tried it with two real devices in one room yet.**

**When Glaud crashes on the OnePlus**, locked and with the screen off, it goes on by itself, and about one second is missing. **Continue recording** works on its lock screen, which stays locked. The notice is folded there, so tap its arrow first to see the button.

**When the power is cut**, as if the battery had died:

| Cut | What is left |
|---|---|
| 7 seconds after the start | 5 seconds |
| 2 seconds after the start | Nothing, because the first five were not over yet |

Both times, which was on the emulated phone, Glaud asked for a tap after the restart, went on with the same recording, and noted what is missing. When nobody tapped, it finished the recording by itself after 15 minutes.

**On a Mac**, a copy of a disk, made while Glaud recorded on it, has only what a power cut would leave:

| Cut | What is left | Before 1 January |
|---|---|---|
| 7 seconds after the start | 5 seconds | Nothing |
| 20 seconds after the start | 15 seconds | Nothing |
| 45 seconds after the start | 40 seconds | 21 seconds |

Until then, a Mac could keep more than 20 seconds in the memory of its disk, although Glaud had asked for them to be saved. macOS has a request of its own for that, which Glaud uses now.

**A whole class on a Mac**, simulated, with a second copy of Glaud as the phone. In 51 minutes, Glaud crashed once, the lid was closed for 25 seconds, and after 45 minutes the Mac died. Both combined have everything, except 12 of 8,936 words. 1.3% of the words are wrong, most of them because they are there twice. [More](MAC.md#this-version)

**One transcript out of two devices**, with 8 minutes of a lecture. The first device is near the professor and stops after 4 minutes. The second one is at the back of the room, where everything is 30 times quieter, and they both run for 30 seconds.

| | Words that are wrong, missing or too many |
|---|---|
| The first one alone, all the time | 6.9% |
| The second one alone, all the time | 8.0% |
| Both combined | 7.8% |
| The same, but the clock of the second one is 3 seconds slow | 7.4% |
| The same, but it is 3 seconds fast | 9.2%, because more words are there twice |

Where one takes over from the other, every sentence is there.

**Two real meetings** of 14 and 17 minutes, where the second device is a copy that was made to sound farther away:

| | 14 minutes | 17 minutes |
|---|---|---|
| The first one alone, all the time | 22.3% | 25.2% |
| The second one alone, all the time | 29.5% | 34.3% |
| Both combined, one half from each | 26.2% | 29.9% |

Glaud tells the same people apart across both devices, and nobody was added because of the change.

In the night to 2 January, all of this was done again, because Glaud raises the first words of a quiet voice since then. The results are the same, apart from a few words that differ elsewhere: 8.1, 8.1 and 9.2% for the lecture, and 26.1 and 30.5% for the meetings.

## Where it is in the code

| What | Where |
|---|---|
| What comes from which, and what is missing | `data/Combination.kt` |
| The new recording is complete before it appears in the list | `create` in `store/Library.kt` |
| Copying the sound, and taking over a file that another Glaud wrote | `audio/OggOpusWriter.kt` |
| Making sure that what was saved outlives a power cut | `data/Storage.kt` |
| The questions | `ui/Combine.kt` |
| Going on by itself, and asking for a tap | `Recovery.kt` on a phone, `DesktopApp.kt` on a computer |
