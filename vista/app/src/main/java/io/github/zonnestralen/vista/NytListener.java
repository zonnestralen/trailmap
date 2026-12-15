package io.github.zonnestralen.vista;

import android.service.notification.NotificationListenerService;

/**
 * Does nothing itself. Granting Vista "notification access" lets it see the NYT app's
 * audio player, so it can press Play after opening an article from the car.
 */
public class NytListener extends NotificationListenerService {}
