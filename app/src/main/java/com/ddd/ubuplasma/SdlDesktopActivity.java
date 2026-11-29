package com.ddd.ubuplasma;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import org.libsdl.app.SDLActivity;
import java.io.File;

public class SdlDesktopActivity extends SDLActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ApkUpdateBridge updates;
    private boolean resumed = false;
    private PcKeyboard pcKeyboard;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (resumed && updates != null) updates.poll();
            if (resumed) handler.postDelayed(this, 1000);
        }
    };

    @Override protected String[] getLibraries() {
        return new String[] {"SDL2", "ddd_sdl"};
    }
    @Override protected String[] getArguments() {
        return new String[] {
            getIntent().getStringExtra("framebuffer"),
            getIntent().getStringExtra("port"),
            getIntent().getStringExtra("token")
        };
    }
    private static native void requestKeyboard();
    private static native void requestCloseWindow();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (mLayout == null) return;
        String framebuffer = getIntent().getStringExtra("framebuffer");
        if (framebuffer != null) updates = new ApkUpdateBridge(this, new File(framebuffer).getParentFile());

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        Button toggle = new Button(this);
        toggle.setText("⋮");
        toggle.setMinWidth(0);
        toggle.setMinimumWidth(0);
        toggle.setContentDescription("Commandes Android");
        LinearLayout actions = new LinearLayout(this);
        actions.setVisibility(View.GONE);
        Button keyboard = new Button(this);
        keyboard.setText("Clavier Android");
        keyboard.setOnClickListener(v -> { actions.setVisibility(View.GONE); if(pcKeyboard != null) pcKeyboard.hide(); requestKeyboard(); });
        actions.addView(keyboard);
        Button pc = new Button(this);
        pc.setText("Clavier PC");
        pc.setOnClickListener(v -> { actions.setVisibility(View.GONE); if (pcKeyboard != null) pcKeyboard.toggle(); });
        actions.addView(pc);
        Button closeWindow = new Button(this);
        closeWindow.setText("Fermer fenêtre");
        closeWindow.setOnClickListener(v -> { actions.setVisibility(View.GONE); requestCloseWindow(); });
        actions.addView(closeWindow);
        Button logs = new Button(this);
        logs.setText("Logs ZIP");
        logs.setOnClickListener(v -> { actions.setVisibility(View.GONE); DiagnosticLogs.share(this); });
        actions.addView(logs);
        Button back = new Button(this);
        back.setText("Retour");
        back.setOnClickListener(v -> finish());
        actions.addView(back);
        toggle.setOnClickListener(v -> actions.setVisibility(actions.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        controls.addView(actions);
        controls.addView(toggle);
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(-2, -2);
        params.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
        params.addRule(RelativeLayout.CENTER_VERTICAL);
        mLayout.addView(controls, params);
        if (mLayout instanceof RelativeLayout) {
            pcKeyboard = new PcKeyboard(this, (RelativeLayout) mLayout);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (updates != null) updates.resumePending();
        handler.removeCallbacks(poll);
        handler.post(poll);
    }

    @Override protected void onPause() {
        resumed = false;
        if (pcKeyboard != null) pcKeyboard.hide();
        handler.removeCallbacks(poll);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(poll);
        if (updates != null) updates.close();
        super.onDestroy();
    }
}
