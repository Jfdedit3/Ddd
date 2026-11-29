package com.ddd.ubuplasma;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import java.util.LinkedHashMap;
import java.util.Map;

public final class PcKeyboard {
    private final Activity activity;
    private final LinearLayout panel;
    private final Map<Integer,Button> modifiers=new LinkedHashMap<>();
    private final Map<Integer,Button> down=new LinkedHashMap<>();
    private boolean azerty=true;
    private static native void sendKey(int symbol,boolean pressed);
    private static native void disableIme();

    public PcKeyboard(Activity activity,RelativeLayout parent){
        this.activity=activity;
        panel=new LinearLayout(activity); panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(3),dp(2),dp(3),dp(3)); panel.setBackgroundColor(Color.rgb(22,27,38));
        panel.setVisibility(View.GONE); panel.setClickable(true);
        RelativeLayout.LayoutParams params=new RelativeLayout.LayoutParams(-1,-2);
        params.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        parent.addView(panel,params); rebuild();
    }
    private int dp(float n){return (int)(n*activity.getResources().getDisplayMetrics().density+0.5f);}
    public void toggle(){if(panel.getVisibility()==View.VISIBLE){hide();return;}disableIme();panel.setVisibility(View.VISIBLE);panel.bringToFront();}
    public void hide(){releaseAll();panel.setVisibility(View.GONE);}
    private void releaseAll(){
        for(Map.Entry<Integer,Button> e:down.entrySet()){sendKey(e.getKey(),false);e.getValue().setAlpha(1f);}down.clear();
        for(Map.Entry<Integer,Button> e:modifiers.entrySet()){
            if(e.getValue().isSelected())sendKey(e.getKey(),false);
            e.getValue().setSelected(false);e.getValue().setAlpha(1f);
        }
    }
    private LinearLayout row(){
        LinearLayout r=new LinearLayout(activity);r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER);panel.addView(r,new LinearLayout.LayoutParams(-1,-2));return r;
    }
    private Button button(LinearLayout r,String text,float weight){
        Button b=new Button(activity);b.setText(text);b.setTextSize(11);b.setAllCaps(false);b.setTextColor(Color.WHITE);b.setBackgroundColor(Color.rgb(52,61,77));
        b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(0);b.setMinimumHeight(0);b.setPadding(0,0,0,0);
        b.setFocusable(false);b.setFocusableInTouchMode(false);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(30),weight);lp.setMargins(dp(2),dp(2),dp(2),dp(2));r.addView(b,lp);return b;
    }
    private void key(LinearLayout r,String label,int sym,float weight){
        Button b=button(r,label,weight);
        b.setOnTouchListener((v,e)->{
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    if(!down.containsKey(sym)){down.put(sym,b);sendKey(sym,true);b.setAlpha(.65f);}return true;
                case MotionEvent.ACTION_UP:case MotionEvent.ACTION_CANCEL:
                    if(down.remove(sym)!=null)sendKey(sym,false);b.setAlpha(1f);return true;
                default:return true;
            }
        });
    }
    private void modifier(LinearLayout r,String label,int sym,float weight){
        Button b=button(r,label,weight);modifiers.put(sym,b);
        b.setOnClickListener(v->{boolean on=!b.isSelected();b.setSelected(on);b.setAlpha(on?.55f:1f);sendKey(sym,on);});
    }
    private void letters(LinearLayout r,String chars){for(char c:chars.toCharArray())key(r,String.valueOf(Character.toUpperCase(c)),c,1);}
    private void rebuild(){
        releaseAll();modifiers.clear();panel.removeAllViews();
        LinearLayout r=row();key(r,"Échap",0xff1b,1.4f);
        for(int i=0;i<12;i++)key(r,"F"+(i+1),0xffbe+i,1);
        Button layout=button(r,azerty?"AZERTY":"QWERTY",2);layout.setOnClickListener(v->{azerty=!azerty;rebuild();});
        Button close=button(r,"×",1);close.setOnClickListener(v->hide());
        r=row();key(r,"`",96,1);letters(r,"1234567890");key(r,"-",45,1);key(r,"=",61,1);key(r,"⌫",0xff08,1.6f);
        r=row();key(r,"Tab",0xff09,1.4f);letters(r,azerty?"azertyuiop":"qwertyuiop");key(r,"[",91,1);key(r,"]",93,1);key(r,"\\",92,1);
        r=row();key(r,"Verr.Maj",0xffe5,1.6f);letters(r,azerty?"qsdfghjklm":"asdfghjkl");key(r,";",59,1);key(r,"'",39,1);key(r,"Entrée",0xff0d,1.6f);
        r=row();modifier(r,"Maj",0xffe1,1.5f);letters(r,azerty?"wxcvbn":"zxcvbnm");key(r,",",44,1);key(r,".",46,1);key(r,"/",47,1);key(r,"↑",0xff52,1);key(r,"Suppr",0xffff,1.4f);
        r=row();modifier(r,"Ctrl",0xffe3,1.3f);modifier(r,"Super",0xffeb,1.3f);modifier(r,"Alt",0xffe9,1.3f);
        key(r,"Espace",32,5);key(r,"←",0xff51,1);key(r,"↓",0xff54,1);key(r,"→",0xff53,1);
        key(r,"Home",0xff50,1.2f);key(r,"End",0xff57,1.2f);key(r,"Pg↑",0xff55,1);key(r,"Pg↓",0xff56,1);
    }
}
