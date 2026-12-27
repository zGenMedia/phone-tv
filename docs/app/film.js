// Plays film files a browser can't open by itself. The file is read a piece at a time, its picture
// is passed on as it is in a wrapping browsers know, and its sound too, or turned into one they
// have when it is Dolby. Nothing is sent anywhere: it all happens in this page. Loaded only when
// a file needs it (see play in app.js).
import { Input, UrlSource, ALL_FORMATS, EncodedPacketSink, AudioSampleSink, AudioSample, Output, Mp4OutputFormat, StreamTarget, EncodedVideoPacketSource, EncodedAudioPacketSource, AudioSampleSource, canEncodeAudio } from './film/mediabunny.js';
import { registerAc3Decoder } from './film/ac3.js';

registerAc3Decoder();

const AHEAD = 40, BEHIND = 25; // seconds kept ready, and kept after they were shown
const Source = window.ManagedMediaSource || window.MediaSource;
const NAMES = { ac3: 'Dolby Digital', eac3: 'Dolby Digital Plus', aac: 'AAC', opus: 'Opus', mp3: 'MP3', flac: 'FLAC', vorbis: 'Vorbis' };

/** Why it can't be done, in a form the page can put into words: 'blocked', 'picture', 'sound' or 'file'. */
class Cannot extends Error { constructor(kind, words) { super(words || kind); this.kind = kind; } }

const plays = (kind, codec) => !!codec && Source.isTypeSupported(kind + '/mp4; codecs="' + codec + '"');
const pause = (ms) => new Promise((r) => setTimeout(r, ms));

/** One SourceBuffer, fed in order. */
class Feed {
  constructor(buffer, video) { this.b = buffer; this.v = video; this.line = Promise.resolve(); }
  settled() { return this.b.updating ? new Promise((r) => this.b.addEventListener('updateend', r, { once: true })) : Promise.resolve(); }
  do(act) { return (this.line = this.line.then(async () => { await this.settled(); await act(); await this.settled(); })); }
  add(bytes, alive) {
    return this.do(async () => {
      for (;;) {
        if (!alive()) return;
        try { this.b.appendBuffer(bytes); return; } catch (e) {
          if (e.name !== 'QuotaExceededError') throw e;
          // The browser's own store is full: let go of what was shown, and wait for the film to move on.
          const upto = this.v.currentTime - 5;
          if (this.b.buffered.length && this.b.buffered.start(0) < upto) { this.b.remove(0, upto); await this.settled(); } else await pause(700);
        }
      }
    });
  }
  empty() { return this.do(() => { if (this.b.buffered.length) this.b.remove(0, Infinity); }); }
  /** Seconds ready after this moment. */
  ahead(t) { for (let i = 0; i < this.b.buffered.length; i++) if (this.b.buffered.start(i) <= t + 0.3 && this.b.buffered.end(i) > t) return this.b.buffered.end(i) - t; return 0; }
  tidy() { const upto = this.v.currentTime - BEHIND; if (!this.b.updating && this.b.buffered.length && this.b.buffered.start(0) < upto - 10) this.do(() => this.b.remove(0, upto)); }
}

/** Sound with more than two channels, brought down to two with the voices kept clear. */
function stereo(sample) {
  const n = sample.numberOfFrames, ch = sample.numberOfChannels, all = [];
  for (let i = 0; i < ch; i++) { const p = new Float32Array(n); sample.copyTo(p, { planeIndex: i, format: 'f32-planar' }); all.push(p); }
  const out = new Float32Array(n * 2), c = ch > 2 ? all[2] : null, sl = ch > 4 ? all[ch > 5 ? 4 : 3] : null, sr = ch > 4 ? all[ch > 5 ? 5 : 4] : null, k = ch > 2 ? 0.55 : 1;
  for (let i = 0; i < n; i++) {
    let l = all[0][i], r = (all[1] || all[0])[i];
    if (c) { l += c[i] * 0.85; r += c[i] * 0.85; }
    if (sl) { l += sl[i] * 0.5; r += sr[i] * 0.5; }
    out[i * 2] = Math.max(-1, Math.min(1, l * k)); out[i * 2 + 1] = Math.max(-1, Math.min(1, r * k));
  }
  let rate = sample.sampleRate, data = out;
  if (rate !== 48000) { // what both ways of sending it on are sure to take
    const m = Math.round(n * 48000 / rate); data = new Float32Array(m * 2);
    for (let i = 0; i < m; i++) { const x = i * rate / 48000, a = Math.min(n - 1, Math.floor(x)), b = Math.min(n - 1, a + 1), f = x - a; data[i * 2] = out[a * 2] * (1 - f) + out[b * 2] * f; data[i * 2 + 1] = out[a * 2 + 1] * (1 - f) + out[b * 2 + 1] * f; }
    rate = 48000;
  }
  return new AudioSample({ data, format: 'f32', numberOfChannels: 2, sampleRate: rate, timestamp: Math.max(0, sample.timestamp) });
}

/**
 * Opens the file at url in this video element.
 * Answers with { sounds: [{name, on}], sound(i), close() }, or throws a Cannot.
 */
async function open(url, video, startAt, forSound) {
  if (!Source) throw new Cannot('file', 'This browser has no way to play it.');
  let opened = false; // once it has answered, a dropped connection is worth more patience
  const input = new Input({ source: new UrlSource(url, { getRetryDelay: (n) => n < (opened ? 5 : 1) ? 0.5 * 2 ** n : null, handleUnhandledError() { } }), formats: ALL_FORMATS });
  let picture, sounds, length;
  try {
    picture = await input.getPrimaryVideoTrack();
    sounds = await input.getAudioTracks();
    length = await input.computeDuration();
    opened = true;
  } catch (e) {
    input.dispose();
    throw new Cannot(e instanceof TypeError || /fetch|network|CORS/i.test(String(e && e.message)) ? 'blocked' : 'file', String(e && e.message));
  }
  if (!picture) { input.dispose(); throw new Cannot('file', 'No picture in it.'); }
  if (forSound && !sounds.length) { input.dispose(); throw new Cannot('silent'); } // it has none, so there is none to bring back
  const look = await picture.getCodecParameterString();
  if (!plays('video', look)) { input.dispose(); throw new Cannot('picture', picture.codec || 'unknown'); }

  // Every sound track that can be played, the one the browser takes as it is before one that has to be turned.
  const into = plays('audio', 'mp4a.40.2') && await canEncodeAudio('aac', { numberOfChannels: 2, sampleRate: 48000, bitrate: 192000 }) ? 'aac' : plays('audio', 'opus') && await canEncodeAudio('opus', { numberOfChannels: 2, sampleRate: 48000, bitrate: 160000 }) ? 'opus' : null;
  const usable = [];
  for (const t of sounds) {
    const codec = await t.getCodecParameterString();
    const asIs = plays('audio', codec);
    if (asIs || (into && await t.canDecode())) usable.push({ track: t, codec: asIs ? codec : into === 'aac' ? 'mp4a.40.2' : 'opus', asIs });
  }
  if (sounds.length && !usable.length) { input.dispose(); throw new Cannot('sound', sounds[0].codec || 'DTS or TrueHD'); }
  let words = null;
  try { words = new Intl.DisplayNames([navigator.language || 'en'], { type: 'language' }); } catch (e) { /* codes will do */ }
  const label = (u, i) => {
    let lang = u.track.languageCode && u.track.languageCode !== 'und' ? u.track.languageCode : '';
    try { if (lang && words) lang = words.of(lang) || lang; } catch (e) { /* the code, then */ }
    return [lang || 'Sound ' + (i + 1), u.track.name || '', NAMES[u.track.codec] || u.track.codec || ''].filter(Boolean).join(' \u00b7 ');
  };

  const media = new Source();
  video.disableRemotePlayback = true; // what ManagedMediaSource asks for on an iPhone
  const address = URL.createObjectURL(media);
  const ready = new Promise((r) => media.addEventListener('sourceopen', r, { once: true }));
  video.src = address;
  await ready;
  media.duration = length;
  const seen = new Feed(media.addSourceBuffer('video/mp4; codecs="' + look + '"'), video);
  let now = usable.length ? 0 : -1;
  const heard = now >= 0 ? new Feed(media.addSourceBuffer('audio/mp4; codecs="' + usable[0].codec + '"'), video) : null;

  let turn = 0, closed = false, broken = null, ends = 0;

  /** A fresh wrapping whose bytes go to this feed. */
  async function wrap(feed, alive, source, kind) {
    const out = new Output({ format: new Mp4OutputFormat({ fastStart: 'fragmented', minimumFragmentDuration: 1 }), target: new StreamTarget(new WritableStream({ write: (c) => feed.add(c.data, alive) })) });
    if (kind === 'video') out.addVideoTrack(source); else out.addAudioTrack(source);
    await out.start();
    return out;
  }
  async function room(feed, alive) { while (alive() && feed.ahead(video.currentTime) > AHEAD) { feed.tidy(); await pause(400); } feed.tidy(); }

  async function sendPicture(at, alive) {
    const sink = new EncodedPacketSink(picture), first = await sink.getKeyPacket(at) || await sink.getFirstKeyPacket();
    if (!first || !alive()) return;
    const source = new EncodedVideoPacketSource(picture.codec), out = await wrap(seen, alive, source, 'video'), about = { decoderConfig: await picture.getDecoderConfig() };
    for await (const p of sink.packets(first)) {
      if (!alive()) { out.cancel().catch(() => { }); return; }
      await source.add(p, about);
      if (p.type === 'key') await room(seen, alive);
    }
    await out.finalize();
  }
  async function sendSound(at, alive) {
    const u = usable[now], t = u.track;
    if (u.asIs) {
      const sink = new EncodedPacketSink(t), first = await sink.getPacket(at) || await sink.getFirstPacket();
      if (!first || !alive()) return;
      const source = new EncodedAudioPacketSource(t.codec), out = await wrap(heard, alive, source, 'audio'), about = { decoderConfig: await t.getDecoderConfig() };
      let n = 0;
      for await (const p of sink.packets(first)) {
        if (!alive()) { out.cancel().catch(() => { }); return; }
        if (p.timestamp < 0) continue; // the run-up some encoders put before the beginning
        await source.add(p, about);
        if (++n % 40 === 0) await room(heard, alive);
      }
      await out.finalize();
      return;
    }
    const source = new AudioSampleSource({ codec: into, bitrate: into === 'aac' ? 192000 : 160000 }), out = await wrap(heard, alive, source, 'audio');
    let n = 0;
    for await (const s of new AudioSampleSink(t).samples(at)) {
      if (!alive()) { s.close(); out.cancel().catch(() => { }); return; }
      const two = stereo(s); s.close();
      await source.add(two); two.close();
      if (++n % 40 === 0) await room(heard, alive);
    }
    await out.finalize();
  }

  /** Starts feeding from a moment in the film. Whatever was being fed before stops by itself. */
  async function from(at, soundOnly) {
    const mine = ++turn, alive = () => mine === turn && !closed;
    ends = 0;
    if (soundOnly) await heard.empty(); else await Promise.all([seen.empty(), heard && heard.empty()]);
    if (!alive()) return;
    const done = () => { if (alive() && ++ends === (heard ? 2 : 1) && media.readyState === 'open') Promise.all([seen.line, heard && heard.line]).then(() => { if (alive() && media.readyState === 'open') try { media.endOfStream(); } catch (e) { /* a seek got in first */ } }); };
    const bad = (e) => { if (alive() && !broken) { broken = e; video.dispatchEvent(new CustomEvent('filmbroken', { detail: e })); } };
    sendPicture(at, alive).then(done, bad);
    if (heard) sendSound(at, alive).then(done, bad);
  }

  const seeking = () => { const t = video.currentTime; if (seen.ahead(t) < 0.2 || (heard && heard.ahead(t) < 0.2)) from(t); };
  video.addEventListener('seeking', seeking);
  const start = startAt > 0 && startAt < length ? startAt : 0;
  if (start) video.currentTime = start;
  await from(start);

  return {
    sounds: () => usable.map((u, i) => ({ name: label(u, i), on: i === now })),
    sound(i) {
      if (i === now || !usable[i]) return;
      now = i;
      heard.do(() => { if (heard.b.changeType) heard.b.changeType('audio/mp4; codecs="' + usable[i].codec + '"'); });
      from(video.currentTime);
    },
    turned: () => now >= 0 && !usable[now].asIs,
    close() {
      closed = true; turn++;
      video.removeEventListener('seeking', seeking);
      try { input.dispose(); } catch (e) { /* already gone */ }
      URL.revokeObjectURL(address);
    }
  };
}

window.PhoneTVFilm = { open };
