package com.ddd.ubuplasma;

import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import org.libsdl.app.SDLActivity;

public class SdlDesktopActivity extends SDLActivity {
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
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (mLayout == null) return;
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        Button keyboard = new Button(this);
        keyboard.setText("Clavier");
        keyboard.setOnClickListener(v -> requestKeyboard());
        controls.addView(keyboard);
        Button close = new Button(this);
        close.setText("Retour");
        close.setOnClickListener(v -> finish());
        controls.addView(close);
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(-2, -2);
        params.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
        params.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        mLayout.addView(controls, params);
    }
}
