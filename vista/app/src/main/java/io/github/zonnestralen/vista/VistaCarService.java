package io.github.zonnestralen.vista;

import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.car.app.CarAppService;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.validation.HostValidator;

/** Entry point for the full-screen car app (Android for Cars App Library). */
public class VistaCarService extends CarAppService {
    @NonNull @Override
    public HostValidator createHostValidator() {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR; // personal app, not on the Play Store
    }

    @NonNull @Override
    public Session onCreateSession() {
        return new Session() {
            @NonNull @Override
            public Screen onCreateScreen(@NonNull Intent intent) {
                return new VistaScreen(getCarContext());
            }
        };
    }
}
