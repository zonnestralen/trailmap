"""Ad-skip experiment, run on GitHub. Round 4b: opening ads, from the first 4 minutes of several episodes per podcast."""
import json, os, subprocess, urllib.request, xml.etree.ElementTree as ET

OUT = "results"
os.makedirs(OUT, exist_ok=True)

def get(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "PodcastPlayer/12 (Android)"}), timeout=60).read()

subprocess.run(["javac", "-d", "cls", "../app/src/main/java/io/github/zonnestralen/podcast/AdWords.java"], check=True)
if not os.path.isdir("model"):
    subprocess.run("curl -sL -o m.zip https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip && unzip -q m.zip && mv vosk-model-small-en-us-0.15 model", shell=True, check=True)
from vosk import Model, KaldiRecognizer
model = Model("model")
for show, feed in [("pivot", "https://feeds.megaphone.fm/pivot"), ("atlantic", "https://feeds.megaphone.fm/audioarticles")]:
    files = []
    for n, it in enumerate(ET.fromstring(get(feed)).findall("./channel/item")[:6]):
        name = f"{OUT}/{show}{n}"
        open(name + ".mp3", "wb").write(get(it.find("enclosure").get("url")))
        rec = KaldiRecognizer(model, 16000)
        rec.SetWords(True)
        p = subprocess.Popen(["ffmpeg", "-loglevel", "quiet", "-i", name + ".mp3", "-t", "250", "-ar", "16000", "-ac", "1", "-f", "s16le", "-"], stdout=subprocess.PIPE)
        with open(name + ".jsonl", "w") as w:
            while True:
                d = p.stdout.read(8000)
                if not d: break
                if rec.AcceptWaveform(d): w.write(rec.Result().replace("\n", " ") + "\n")
            w.write(rec.FinalResult().replace("\n", " ") + "\n")
        os.remove(name + ".mp3")
        files.append(name + ".jsonl")
        words = []
        for line in open(name + ".jsonl"): words += json.loads(line).get("result", [])
        print(f"START {show}{n} {it.findtext('title')}: " + " ".join("[%d]%s" % (x["start"], x["word"]) if i % 15 == 0 else x["word"] for i, x in enumerate(words) if x["start"] < 200))
    for k in (2, 3, 6):
        print(f"\n===== {show}, {k} episodes")
        print(subprocess.run(["java", "-cp", "cls", "io.github.zonnestralen.podcast.AdWords", "--openings", *files[:k]], capture_output=True, text=True).stdout)
