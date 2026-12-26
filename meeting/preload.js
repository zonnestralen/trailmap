'use strict';
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('api', {
  info: () => ipcRenderer.invoke('app:info'),
  getSettings: () => ipcRenderer.invoke('settings:get'),
  setSettings: (patch) => ipcRenderer.invoke('settings:set', patch),
  openExternal: (url) => ipcRenderer.invoke('open:external', url),

  theme: (t) => ipcRenderer.send('theme', t),

  sttStart: (opts) => ipcRenderer.invoke('stt:start', opts),
  sttStop: () => ipcRenderer.invoke('stt:stop'),
  sttAudio: (buf) => ipcRenderer.send('stt:audio', buf),
  onSttEvent: (fn) => ipcRenderer.on('stt:event', (e, m) => fn(m)),
  onSttStatus: (fn) => ipcRenderer.on('stt:status', (e, m) => fn(m)),
  sttDrain: () => ipcRenderer.invoke('stt:drain'),
  sttRegroup: (meetingId) => ipcRenderer.invoke('stt:regroup', meetingId),

  modelsState: () => ipcRenderer.invoke('models:state'),
  modelsDownload: () => ipcRenderer.invoke('models:download'),
  modelsCancel: () => ipcRenderer.invoke('models:cancel'),
  onModelsProgress: (fn) => ipcRenderer.on('models:progress', (e, m) => fn(m)),

  setRecording: (on) => ipcRenderer.send('rec:state', on),
  onProblem: (fn) => ipcRenderer.on('app:problem', (e, t) => fn(t)),

  audioBegin: (id) => ipcRenderer.invoke('audio:begin', id),
  audioEnd: () => ipcRenderer.invoke('audio:end'),

  listMeetings: () => ipcRenderer.invoke('meetings:list'),
  getMeeting: (id) => ipcRenderer.invoke('meetings:get', id),
  saveMeeting: (m) => ipcRenderer.invoke('meetings:save', m),
  saveMeetingNow: (m) => ipcRenderer.sendSync('meetings:saveSync', m),
  actionMeetings: () => ipcRenderer.invoke('actions:meetings'),
  exportActions: (markdown, format) => ipcRenderer.invoke('actions:export', { markdown, format }),
  deleteMeeting: (id) => ipcRenderer.invoke('meetings:delete', id),
  showAudio: (id) => ipcRenderer.invoke('meetings:showAudio', id),
  exportMeeting: (meeting, format) => ipcRenderer.invoke('export', { meeting, format }),

  claude: (req) => ipcRenderer.invoke('claude:run', req),
  claudeAbort: (reqId) => ipcRenderer.send('claude:abort', reqId),
  onClaudeDelta: (fn) => ipcRenderer.on('claude:delta', (e, m) => fn(m)),

  checkUpdate: () => ipcRenderer.invoke('update:check'),
});
