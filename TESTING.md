# Testing Myna on your phone

Whether the app can record calls depends on the phone: makers change the part of Android it
relies on. A report from your phone, working or not, tells everyone else with that model what to
expect. The basic test takes about five minutes.

**Never attach a call recording to a report.** It contains other people's voices, and issues are
public.

## Before you start

- Install the [latest release](https://github.com/joroizin/myna-call-recorder/releases/latest) and
  follow the setup checklist in the app. The [README](README.md#install) explains how to install.
- Call someone who knows the call is recorded and agrees to it. Recording calls is regulated, and
  many places require everyone's consent.

## The basic test

1. Make a phone call of about 20 seconds, holding the phone to your ear. Both of you should say
   something.
2. Hang up and open Myna. Is the call in the list?
3. Play it. Can you hear yourself? Can you hear the other person? In standard quality the other
   person is much quieter than you; that is expected. Silence is not.

That is enough for a useful report.

## Optional extras

Do the ones that match how you use your phone.

- **Speakerphone or headset.** Repeat the basic test on speakerphone, or with a Bluetooth or
  wired headset.
- **Internet calls.** Turn on **Settings → Record automatically → Internet calls** and make a
  WhatsApp, Signal or Telegram call.
- **Names for internet calls.** With Internet calls on and Shizuku running, turn on **Settings →
  Record automatically → Names for internet calls** and make a call in the app you use. Does
  the recording show the right name, number and direction? Say which calling app it was.
- **High quality recording.** If you use [Shizuku](README.md#high-quality-recording-optional),
  turn on **Settings → Recording quality → High quality recording** and make a call. Is the
  recording marked **High quality** in the list, and are both sides equally clear?
- **Recordings folder.** Under **Settings → Storage → Recordings folder**, choose a folder.
  Android does not allow the top level of the internal storage, so pick or create a folder
  inside it. Make a call. Does the file appear in that folder, does it play in the app, and
  does deleting it in the app remove the file?

## Send the report

Open a
[device report](https://github.com/joroizin/myna-call-recorder/issues/new?template=device_report.yml).
It asks for:

- the phone model and the Android version, including the maker's skin (One UI, HyperOS, ...);
- the app version: press and hold the app icon and open **App info**; the version is usually at
  the bottom of that page;
- what happened in each test you did.

If something did not work, add the diagnostic log: **Settings → Diagnostic log → Copy**, then
paste it into the Notes field. The log holds technical events only, such as audio modes and
recorder results. It never contains phone numbers or names, but for an internet call it names the
calling app, so read it over before you post it.

If the app crashed or did something clearly wrong, open a
[bug report](https://github.com/joroizin/myna-call-recorder/issues/new?template=bug_report.yml)
instead.

Thank you. This is a one-person project, and reports like yours are how it gets better.
