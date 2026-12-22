# AI Meeting assist (Windows)

Desktop app for in-room meetings: live transcript in Dutch and English with speaker labels (ElevenLabs Scribe v2 Realtime), an AI side panel to ask questions during the meeting, and a summary with decisions and action points at the end (Claude). Meetings are stored only on the PC (`%APPDATA%\AI Meeting assist\meetings`) and export to Word or Markdown.

- First run: open Settings and paste an ElevenLabs API key (speech-to-text access) and a Claude API key. Keys are encrypted with Windows' own data protection.
- Build: push to `main` builds `AI-Meeting-Assist-Setup.exe` on GitHub Actions (`.github/workflows/meeting.yml`), released as `meeting-N` and under the fixed tag `meeting`. The installer is not code-signed, so Windows asks "More info, Run anyway" once.
- Run locally: `npm install`, then `npm start`.
- Test hooks: `MEETING_STT_URL`, `MEETING_CLAUDE_URL`, `MEETING_DATA_DIR` and `MEETING_FAKE_AUDIO` (a WAV file used as the microphone) point the app at mock services.
