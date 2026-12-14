package io.github.zonnestralen.vista;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.car.app.AppManager;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.SurfaceCallback;
import androidx.car.app.SurfaceContainer;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.Template;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

/** The car screen: the photo drawn edge to edge on the map surface, with one "Next" button. */
public class VistaScreen extends Screen implements SurfaceCallback, Vista.Listener {
    private final Vista vista;
    private final Painter painter = new Painter();
    private Surface surface;
    private Rect visible;

    VistaScreen(@NonNull CarContext carContext) {
        super(carContext);
        vista = Vista.get(carContext);
        getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override public void onCreate(@NonNull LifecycleOwner o) {
                carContext.getCarService(AppManager.class).setSurfaceCallback(VistaScreen.this);
                vista.addListener(VistaScreen.this);
                vista.start();
            }
            @Override public void onDestroy(@NonNull LifecycleOwner o) {
                vista.removeListener(VistaScreen.this);
                vista.stop();
            }
        });
    }

    @NonNull @Override
    public Template onGetTemplate() {
        Action next = new Action.Builder()
                .setTitle("Zoom")
                .setOnClickListener(vista::next)
                .build();
        return new NavigationTemplate.Builder()
                .setActionStrip(new ActionStrip.Builder().addAction(next).build())
                .build();
    }

    @Override public void onVistaChanged() { draw(); }

    @Override public void onSurfaceAvailable(@NonNull SurfaceContainer c) {
        surface = c.getSurface();
        draw();
    }

    @Override public void onVisibleAreaChanged(@NonNull Rect r) {
        visible = new Rect(r);
        draw();
    }

    @Override public void onStableAreaChanged(@NonNull Rect r) {
        if (visible == null) visible = new Rect(r);
        draw();
    }

    @Override public void onSurfaceDestroyed(@NonNull SurfaceContainer c) {
        surface = null;
    }

    private void draw() {
        Surface s = surface;
        if (s == null || !s.isValid()) return;
        Canvas canvas = null;
        try {
            canvas = s.lockCanvas(null);
            painter.draw(canvas, vista.shown(), vista.status(), visible);
        } catch (Exception e) {
            Log.w("Vista", "draw", e);
        } finally {
            if (canvas != null) {
                try { s.unlockCanvasAndPost(canvas); } catch (Exception ignored) {}
            }
        }
    }
}
