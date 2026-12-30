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
    private static final String TAG = "GoBart";
    private static final Locale NL = new Locale("nl", "NL"), EN = Locale.US;
    private static final Locale[] LANGUAGE = {NL, EN, NL}; // a Dutch voice would read "go" with a Dutch g
    private static final String[] WORDS = {"Bart!", "Go! Go! Go!", "L. T. A. P. 2027!"}, NAME = {"bart", "go", "ltap"};
    private static final int TRIES = 8;

    private final AudioAttributes sound = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private AudioManager audio;
    private AudioFocusRequest focus;
    private TextToSpeech tts;
    private boolean ready, open;
    private int round, part, tries; // round: which opening of the app, so that an answer about an earlier one is ignored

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
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { runOnUiThread(() -> after(id, true)); }
                @Override public void onError(String id) { runOnUiThread(() -> after(id, false)); }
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
        round++;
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
        round++; part = 0; tries = 0;
        say();
    }

    /** One part at a time: a phone that uses a voice for the first time fetches it first, and answers with an error until it is there. */
    private void say() {
        // After all tries the phone's own voice says it
        Locale language = tries < TRIES ? LANGUAGE[part] : Locale.getDefault();
        int found = tts.setLanguage(language);
        if (found < TextToSpeech.LANG_AVAILABLE) Log.w(TAG, "no voice for " + language + ": " + found);
        String id = round + "/" + part + "/" + tries;
        if (tts.speak(WORDS[part], TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) after(id, false);
    }

    private void after(String id, boolean said) {
        if (!open || !id.equals(round + "/" + part + "/" + tries)) return;
        Log.i(TAG, (said ? "done " : "error ") + NAME[part] + " try " + tries);
        if (said || tries == TRIES) { part++; tries = 0; } else tries++;
        if (part == WORDS.length) { audio.abandonAudioFocusRequest(focus); return; }
        int now = round;
        getWindow().getDecorView().postDelayed(() -> { if (open && now == round) say(); }, said ? 0 : 1000);
    }
}
