# Folders, notes, voices and meetings

How Glaud keeps your classes apart, takes your own notes into the summary, learns who is speaking, and notices when a group agrees to meet. None of it is needed to record, and nothing of it can harm a recording.

## Folders

Make a folder for each class, or for anything else that keeps coming back. **Open it and record there.** The recording is in it from the start, and is called like it: `Biology 101`, or `Biology 101 meeting`.

The pencil next to its name leads to the rest: the number of your group, [names and terms](PLAN.md#names-and-terms) that Glaud listens for, and deleting the folder.

- **Started without a folder?** The likely ones are right below the name of the recording, also while it runs. One tap moves it there. Folders that are usually recorded at this time of the week come first.
- **A new folder takes in the recordings that are already called like it.** So if you have been typing "Biology 101", make a folder with that name.
- **When a folder gets another name**, its recordings follow. Those that you named yourself keep their names.
- **When a folder is deleted, its recordings stay**, with the names that they have. Glaud also still knows the voices. Only the list of people and the names and terms are gone.
- **Names and terms** that you add later count for new recordings right away. Older ones offer **Transcribe again**, and keep their transcript until the new one is done.
- **Import audio** puts a file into the folder that is open.

## Notes

**Write a note for the summary** is below a running recording, and in every recording afterwards. A note belongs to the moment when you begin to type, because that is what it is about. Enter saves it, and Shift with Enter starts a new line. What is still in the field when the recording stops is saved too. Tap a note to change it. Without any text, it is removed.

Whatever writes the summary, a chat app or a local model, gets each note where it belongs:

```text
[10:24] (My note: ask whether the second step is on the exam)
```

The instructions say that you typed these lines, that every one of them has to be used, and that it should do what they ask for. If you send the sound instead of the text, the notes are in the instructions. **Ask** finds them as well.

## Who is speaking

Glaud tells voices apart by itself. This is how they get their names:

1. **Say who is there.** In the folder, under **Who speaks here?**, add your professor and your group. You are always there, as **Me**.
2. **Tap a name while that person talks** during a recording. Or do nothing, and the transcript asks afterwards: **Who is Speaker 1?**, with a button to listen, and with the names to choose from.
3. **From then on, Glaud recognizes the voice**, in every folder, and in the recordings that you already have. In the folder, the name gets a check mark.

If a name is wrong, tap it in the transcript and say who it is, because the last word counts. **This is not Ana** only takes the name away. If you change how someone is called, older transcripts change too, but not the summaries that are written already. **Forget this voice** stops Glaud from recognizing it.

The summary learns who the professor is, who is in your group and who made the recording. It is also told that a machine told the voices apart, so that a name can be wrong.

**How it works**

- Speech is cut into short pieces: at a pause, at the end of a sentence once there is a second of speech, and after 4 seconds at the latest. In a discussion, the next person often begins without a pause.
- Each piece gets a voiceprint, which is 256 numbers. From a likeness of 0.5 on, two of them belong to the same person.
- Nobody sounds the same in every room. So Glaud keeps up to five voiceprints for each name, and 200 in all.
- Names found by voice are looked up whenever a transcript is read. Only what you said about this very recording is saved in it.
- A tap counts for whoever did most of the talking between 3 seconds before it and 1 second after it. If several did, it counts for nobody.

**Measured.** With computer voices, a lecture of 29 minutes keeps a single speaker, up close and from far away. In four made-up talks between four voices each, 99 to 100% of the words went to the right person up close. From far away it was as good in three of them, and 84% in one, where two people became one. A single tap for each name was enough, and every voice that had a name got it. **Real voices are harder:** in four real meetings, about 80% of the words went to the right person, see [PLAN.md](PLAN.md#measurements). Whether a name is recognized again in the next recording has only been tried with computer voices.

## Group discussions

If a group talked something over in a class, the summary has the heading **Group discussion**: who suggested what, what they agreed on, who does what until when, and what they left open. A meeting has **Discussion**, **Decisions** and **Open questions**. In both, a date that was only suggested does not count as agreed.

Tried with the larger local model and made-up classes: it said who had suggested what, kept a meeting apart that nobody had settled, used the notes, and made up no discussion in a lecture without one.

## Meetings for the calendar

When people in a recording arrange to meet, Glaud asks whether it belongs in your calendar:

| What they said | What you see |
|---|---|
| "How about Wednesday at four?" "Works for me." | **Meeting on Wed 30 Dec, 16:00**, a green card at the top. The notification that the transcript is ready mentions it, too |
| "How about Wednesday at four?" "Not sure, I have to check my shifts first." | **Meeting on Wed 30 Dec, 16:00?**, a quiet card further down |
| "We should meet again." "Let's decide that in the group chat." | **Another meeting?**, a quiet card as well |

**Add to calendar** asks for the number of your group, if the folder does not have it yet, and for an agenda and notes. Then Google Calendar opens with everything filled in, and the title `Group 3, Biology 101`. **The meeting is only added once you save it there.** On a phone this is the app, or another calendar if it is not installed. On a computer it is the website. If nobody settled on a day, the calendar starts with today, and Glaud reminds you to change that.

**No model has to understand anything for this.** It goes by the words that are usual in English, so in other languages it finds nothing:

- A plan starts with an invitation, such as "we should meet" or "when are you free?", or with a suggestion, such as "how about Friday?".
- Only days and times that are said like a suggestion count. "My shift starts at three" does not.
- It is agreed when somebody says that it works for them, or when another person says yes. After a "no", an "I have to check" or a "let's decide later", it is open again. The last word counts.
- The class itself is not another meeting, so its own time of the week is left out. So are times that have passed.
- The device that made the recording asks, so that nothing gets into a calendar twice. An imported file does not say which Friday was meant, so it does not ask at all.

**Measured on made-up talks:** a language model wrote 69 talks between students, without knowing the rules, and what is right in each was noted by hand. Of 32 meetings that people agreed on, Glaud finds 29. It never took one for agreed that was not. The rules were improved with these talks, so new ones will go less well. In four made-up lectures it only noticed office hours, and showed them as open. Three hours of talk take less than half a second on a Mac.

## On two devices

Paired devices share the folders with their people, names and terms, and the voices. A phone asks the computer whenever Glaud is opened, a computer when its window is, and both after a change. **All devices need this version for that.** An older one still sends its recordings and gets the text back.

What you add to a recording on the phone afterwards also reaches the computer: its name, notes, pictures and folder.

**What does not work**

- What you add **on the computer** to a recording of the phone stays there: names, notes and pictures.
- If a recording got a name on both, the one from the phone wins as soon as something else about it changes there.
- Taking a recording out of its folder on the phone does not reach the computer. Moving it to another one does.
- An empty list of names and terms never replaces one with something in it, and neither does an empty group number. To get rid of them, remove them on both. If both lists were changed, the later one counts.
- Somebody whom you took out of a folder comes back, if the other device changed the folder after that, before it had heard of it.
- When a person gets another name, transcripts on the other device keep the old one where it was given by hand.
- Without a direct connection, only the relay, forgotten voices are not passed on until the two meet again.
- A phone with an older version gets the text without the names that the computer found by voice.

## In the code

| Part | Where |
|---|---|
| What a folder is, and how two versions of it become one | `data/Folder.kt` |
| Keeping folders, and which one is likely | `store/Folders.kt` |
| Notes and taps | `data/Recording.kt`, and `writeNote` in `store/Library.kt` |
| Names for voices | `data/KnownVoice.kt`, `store/Voices.kt`, and `finishTranscript` in `store/Library.kt` |
| Telling voices apart | `cutSpeech` in `speech/Transcriber.kt`, and `speech/SpeakerLinker.kt` |
| What a summary is told | `prompt/SummaryPrompt.kt` |
| Days and times in spoken text | `calendar/SpokenDates.kt` |
| Who agreed to what | `calendar/Appointments.kt` |
| Which meetings Glaud asks about | `meetingsIn` in `Glaud.kt` |
| What goes into the calendar | `calendar/CalendarEvent.kt`, and `openCalendar` in `Phone.kt` and `DesktopChat.kt` |
| Between devices | `Known` in `sync/Messages.kt`, `Sender.kt` and `Receiver.kt` |
| The screens | `ui/Folders.kt`, `ui/People.kt`, `ui/Notes.kt` and `ui/Meetings.kt` |

**To change how meetings are found**, first add a talk to `talks.txt` with what is right in it, or a few lines to `AppointmentsTest.kt`, and see it fail.
