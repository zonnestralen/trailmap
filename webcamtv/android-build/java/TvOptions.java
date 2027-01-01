package io.github.zonnestralen.webcamtv;

import android.content.Context;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.OptionsProvider;
import com.google.android.gms.cast.framework.SessionProvider;
import java.util.List;

/** Google's Cast library reads here which page the TV has to open. */
public class TvOptions implements OptionsProvider {
    @Override
    public CastOptions getCastOptions(Context c) {
        return new CastOptions.Builder().setReceiverApplicationId(c.getString(R.string.receiver_id)).setStopReceiverApplicationWhenEndingSession(true).build();
    }

    @Override
    public List<SessionProvider> getAdditionalSessionProviders(Context c) { return null; }
}
