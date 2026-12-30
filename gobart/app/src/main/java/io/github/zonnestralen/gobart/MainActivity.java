package io.github.zonnestralen.gobart;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

import java.util.Locale;

/** Says "Bart, go, go, go! LTAP 2027!" every time the app is opened, and shows the same words. That is all it does. */
public class MainActivity extends Activity {
    private static final String TAG = "GoBart", LAST = "ltap";
    private static final Locale NL = new Locale("nl", "NL"), EN = Locale.US;

    private final AudioAttributes sound = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private AudioManager audio;
    private AudioFocusRequest focus;
    private TextToSpeech tts;
    private boolean ready, open;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        TextView text = new TextView(this);
        text.setText(R.string.cheer);
        text.setTextColor(getColor(R.color.text));
        text.setTypeface(android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL));
        text.setGravity(Gravity.CENTER);
        text.setMaxLines(5);
        text.setAutoSizeTextTypeUniformWithConfiguration(24, 120, 2, android.util.TypedValue.COMPLEX_UNIT_SP);
        int side = Math.round(24 * getResources().getDisplayMetrics().density);
        text.setPadding(side, side * 2, side, side * 2);
        setContentView(text);

        audio = getSystemService(AudioManager.class);
        // Music or a podcast goes quieter while the app speaks
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(sound).build();
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        tts = new TextToSpeech(this, status -> runOnUiThread(() -> {
            if (isDestroyed()) return;
            if (status != TextToSpeech.SUCCESS) { Log.e(TAG, "no speech engine: " + status); return; }
            tts.setAudioAttributes(sound);
            tts.setSpeechRate(1.1f);
            tts.setPitch(1.15f);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { Log.i(TAG, "start " + id); }
                @Override public void onDone(String id) { Log.i(TAG, "done " + id); if (id.equals(LAST)) audio.abandonAudioFocusRequest(focus); }
                @Override public void onError(String id) { Log.e(TAG, "error " + id); if (id.equals(LAST)) audio.abandonAudioFocusRequest(focus); }
            });
            ready = true;
            if (open) cheer();
        }));
    }

    @Override protected void onStart() {
        super.onStart();
        open = true;
        if (ready) cheer();
    }

    @Override protected void onStop() {
        open = false;
        if (ready) tts.stop();
        audio.abandonAudioFocusRequest(focus);
        super.onStop();
    }

    @Override protected void onDestroy() {
        tts.shutdown();
        super.onDestroy();
    }

    private void cheer() {
        audio.requestAudioFocus(focus);
        say(NL, "Bart!", "bart", TextToSpeech.QUEUE_FLUSH);
        say(EN, "Go! Go! Go!", "go", TextToSpeech.QUEUE_ADD); // a Dutch voice would read this with a Dutch g
        say(NL, "L. T. A. P. 2027!", LAST, TextToSpeech.QUEUE_ADD);
    }

    /** The language belongs to the one sentence. A phone without that voice keeps the voice it has, so it always speaks. */
    private void say(Locale language, String words, String id, int queue) {
        int found = tts.setLanguage(language);
        if (found < TextToSpeech.LANG_AVAILABLE) Log.w(TAG, "no voice for " + language + ": " + found);
        tts.speak(words, queue, null, id);
    }
}
