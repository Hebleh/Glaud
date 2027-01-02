# Folders, notes, voices and dates

How Glaud keeps your classes apart, takes your own notes into the summary and learns who is speaking, and how dates get into your calendar. None of it is needed to record, and nothing of it can harm a recording.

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

The summary learns who the professor is, who is in your group and who made the recording. It is also told that a machine told the voices apart, so that a name can be wrong, and not to write "he" or "she" about anybody who speaks, because nothing says which one is right.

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

## Dates for your calendar

**Your chat app does this, not Glaud.** The instructions for the summary also ask for a list of everything that was confirmed and is still to come:

| What was said | In the list? |
|---|---|
| "How about Wednesday at four?" "Works for me." | Yes, with its date |
| "Next week's lesson moves to Thursday at two, in room 4B." | Yes, with the room |
| "Your lab reports are due this Friday at noon." | Yes |
| "We might visit the garden in October." | No, that is only an idea |
| "How about Wednesday at four?" "Not sure, I have to check my shifts first." | No, that is still open |

At the end, the chat app asks whether to add these to your calendar. **It is told to add nothing before you say yes.** If it has no way into your calendar, you only get the list.

**Connect your calendar once**, in the chat app itself. This is what their own pages said on 30 December 2026:

| Chat app | What to connect | Good to know |
|---|---|---|
| [Gemini](https://support.google.com/gemini/answer/15305236) | Google Workspace, under **Customize** and **Connectors** on gemini.google.com. **Keep Activity** has to be on | Afterwards, it shows a button to undo |
| [Claude](https://claude.com/docs/connectors/google/calendar) | The Google Calendar connector, on every plan | Changes need your approval, unless you turn that off |
| [ChatGPT](https://help.openai.com/articles/11487775-apps-in-chatgpt) | The Google Calendar app | It depends on your plan and your region whether you have it |

**What Glaud adds to make it easier**

- **The dates of the next seven days**, because models are bad at finding out which date a Friday is. Also the time when the recording began, for "next week, same time".
- **What to call a meeting of your group**, such as `Group 3, Biology 101`, if the folder has the number.
- **For an imported file**, nobody knows which Friday was meant. So the chat app is told to ask for the day of the recording first.

A summary written on the device itself has dates and deadlines too, but does nothing with a calendar. **Nobody has tried this in the real chat apps yet.** What a small model on the PC made of it is in [PLAN.md](PLAN.md#status).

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
| What only a chat app is told, about dates | `outlineWithCalendar` in `prompt/SummaryPrompt.kt` |
| Between devices | `Known` in `sync/Messages.kt`, `Sender.kt` and `Receiver.kt` |
| The screens | `ui/Folders.kt`, `ui/People.kt` and `ui/Notes.kt` |
