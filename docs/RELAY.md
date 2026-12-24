# Relay

The relay lets your phone or laptop send recordings to your computer at home from any network, including school Wi-Fi that blocks devices from reaching each other. It is a small script in your own Google account that passes encrypted files on through a folder in your Google Drive.

You only need it when the devices cannot reach each other directly. Glaud always tries that first, because it is faster. [Tailscale](https://tailscale.com) is an alternative if you can install it on both devices.

## Set it up

It takes about five minutes, on the computer that does the work. Use a personal Google account, because schools and companies often block this.

1. In Glaud, open **Settings** and turn on **Transcribe and summarize recordings from my other devices**.
2. Click **Copy the relay script**. A new Google Apps Script project opens in your browser.
3. Replace everything in the editor with the copied script, and save.
4. Click **Deploy**, then **New deployment**. Choose the type **Web app**, and set:
   - **Execute as:** Me
   - **Who has access:** Anyone
5. Click **Deploy** and allow access. Google warns that it has not verified the app. That is expected, because the app is your own script: choose **Advanced**, then continue to it.
6. Copy the **web app URL**, which ends in `/exec`. In Glaud, click **Enter its address** and paste it. Glaud checks that it works.
7. On your phone or laptop, pair with the computer again, or use it once on the same network. Either way it learns about the relay.

The computer has to be on, with Glaud running. It looks for new recordings every two minutes, and never while it is recording.

## What Google can see

Recordings and notes are encrypted on your device before they are sent. The key comes from the pairing code and is never sent to Google. Google can see when files were sent, how large they are, and from where.

- **Anyone** in the settings above means that no Google sign-in is needed. The script still refuses everybody who does not know the secret that Glaud put into it.
- Google asks for access to your whole Drive, because its permissions are not finer than that. The script only uses the folder **Glaud relay**, which it creates.
- Files move to your Drive's bin once they have arrived, or after 14 days if nobody collected them. Google empties the bin after 30 days. The original recording always stays on the device that made it.

## When something is wrong

| What you see | What to do |
|---|---|
| "This script has another secret" | The script was copied from another computer. Copy it again from this one. |
| It asks for a sign-in, or access is denied | Set **Who has access** to **Anyone**, not "Anyone with a Google account". |
| You changed the script and nothing happened | Google keeps serving the old version. Choose **Manage deployments**, edit it, and pick **New version**. |
| Recordings wait on the phone | Check that the computer is on, and look for an error next to the relay in its settings. |

To stop using it, click **Turn off** in Glaud, then delete the script and the **Glaud relay** folder.

## For developers

- The script is `relay/Code.gs`. Its tests run it against a stand-in for Google: `node --test relay/test/*.test.mjs`.
- `Mailbox.kt` has the client and the encryption (AES-256-GCM, with the file name authenticated). `Sender.kt` is the sending side, `Receiver.kt` the computer's.
- A recording is split into 2 MB parts. Sending continues where it stopped, and a small job file goes last, so the computer never starts on half a recording.
- Google answers a POST with a redirect to where the reply can be fetched, which `ScriptMailbox` follows by hand.
