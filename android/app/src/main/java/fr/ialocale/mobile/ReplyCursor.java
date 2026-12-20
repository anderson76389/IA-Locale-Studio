package fr.ialocale.mobile;

import android.animation.ValueAnimator;
import android.graphics.drawable.GradientDrawable;
import android.text.Layout;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

/** A trailing dot in the turn's overlay. It never changes line breaks,
 * selectable text or accessibility output. No repeating animation. */
final class ReplyCursor implements ViewTreeObserver.OnPreDrawListener, Choreographer.FrameCallback {
    private final TextView answer;
    private final ViewGroup turn;
    private final View dot;
    private final int size;
    private final Choreographer frames=Choreographer.getInstance();
    private boolean dirty,visible,fading;
    private long fadeStart,fadeDuration;

    ReplyCursor(TextView answer,int size){
        this.answer=answer;
        this.size=size;
        turn=(ViewGroup)answer.getParent();
        dot=new View(answer.getContext());
        GradientDrawable shape=new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(answer.getCurrentTextColor());
        dot.setBackground(shape);
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dot.layout(0,0,size,size);
        dot.setAlpha(0f);
        turn.getOverlay().add(dot);
        answer.getViewTreeObserver().addOnPreDrawListener(this);
    }

    // Anchor the fade to the same vsync as the last glyph. Starting a
    // separate property animator at pre-draw can lose the next refresh.
    void advance(long frameTime,boolean endOfBurst){
        dirty=true;
        stopFade();
        if(!endOfBurst||!ValueAnimator.areAnimatorsEnabled())return;
        float scale=android.os.Build.VERSION.SDK_INT>=33?ValueAnimator.getDurationScale():1f;
        fadeDuration=(long)(160_000_000L*scale);
        if(fadeDuration<=0)return;
        fadeStart=frameTime;
        fading=true;
        frames.postFrameCallback(this);
    }

    private void stopFade(){
        if(fading)frames.removeFrameCallback(this);
        fading=false;
    }

    @Override public void doFrame(long now){
        if(!fading)return;
        float left=1f-Math.max(0L,now-fadeStart)/(float)fadeDuration;
        if(left<=0){hide();return;}
        dot.setAlpha(.85f*left);
        frames.postFrameCallback(this);
    }

    @Override public boolean onPreDraw(){
        if(!dirty)return true;
        dirty=false;
        Layout layout=answer.getLayout();
        if(layout==null||layout.getLineCount()==0){hide();return true;}
        int line=layout.getLineCount()-1;
        // Outside the last glyph, also for RTL. Omit at a full line edge.
        float x=answer.getTotalPaddingLeft()+(layout.getParagraphDirection(line)>0
                ?layout.getLineRight(line)+size*.5f:layout.getLineLeft(line)-size*1.5f);
        float y=answer.getTotalPaddingTop()+(layout.getLineTop(line)+layout.getLineBottom(line)-size)*.5f;
        if(x<0||x+size>answer.getWidth()){hide();return true;}
        dot.setTranslationX(answer.getLeft()+x);
        dot.setTranslationY(answer.getTop()+y);
        visible=true;
        dot.setAlpha(.85f);
        return true;
    }

    void hide(){
        dirty=false;
        stopFade();
        if(!visible)return;
        visible=false;
        dot.setAlpha(0f);
    }

    void close(){
        hide();
        ViewTreeObserver observer=answer.getViewTreeObserver();
        if(observer.isAlive())observer.removeOnPreDrawListener(this);
        turn.getOverlay().remove(dot);
    }
}
