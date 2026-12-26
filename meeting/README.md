# AI Meeting assist (Windows)

Desktop app for in-room meetings: live transcript in Dutch and English with speaker labels (on the PC by default, or ElevenLabs Scribe v2 Realtime), an AI side panel to ask questions during the meeting, and a summary with decisions and action points at the end (Claude). Meetings are stored only on the PC (`%APPDATA%\AI Meeting assist\meetings`) and export to Word or Markdown.

- Transcription on the PC (default): `local-stt.js` runs Silero VAD, NVIDIA Parakeet TDT 0.6B v3 (int8, 25 European languages) and a CAM++ speaker embedding model through `sherpa-onnx-node`, in a utility process (`stt-worker.js`). Settings downloads the models once (about 520 MB) from the sherpa-onnx releases into `%APPDATA%\AI Meeting assist\models`. Long stretches of speech are split at quiet moments; speakers are grouped live and again after Stop. It sends ElevenLabs-shaped messages, so the window treats both engines alike.
- ElevenLabs stays available in Settings, Transcription. Paste its key under Keys and privacy. A Claude API key is needed for questions and summaries; each meeting has an "AI on/off" switch, and with AI off nothing goes to Claude.
- Keys are encrypted with Windows' own data protection.
- During a meeting: the focus view (⛶, Ctrl+Shift+F, on by default when recording starts) shows only the transcript, the questions panel, a "Mark moment" button (Ctrl+M) and who has talked how much. Marked moments get a ★ and the summary covers them.
- Action points: ☑ in the header lists the action points of every meeting summary, with Open/Done, person ("Mine" uses the name in Settings), date and search filters, grouped by meeting or by person, and Copy/Markdown/Word export. Ticking one off changes `- [ ]` to `- [x]` in that meeting's summary (and keeps it ticked when the summary is rewritten).
- Build: push to `main` builds `AI-Meeting-Assist-Setup.exe` on GitHub Actions (`.github/workflows/meeting.yml`), released as `meeting-N` and under the fixed tag `meeting`. The installer is not code-signed, so Windows asks "More info, Run anyway" once.
- Run locally: `npm install`, then `npm start`.
- Test hooks: `MEETING_STT_URL`, `MEETING_CLAUDE_URL`, `MEETING_DATA_DIR` and `MEETING_FAKE_AUDIO` (a WAV file used as the microphone) point the app at mock services. `MEETING_MODEL_URL` downloads the speech models from another address; `MEETING_STT_SLOW` (ms per second of speech) pretends the PC is slow.
- `whats-new.txt` becomes the release text; the app shows its `- ` lines under "What is new" in the update pop-up.
