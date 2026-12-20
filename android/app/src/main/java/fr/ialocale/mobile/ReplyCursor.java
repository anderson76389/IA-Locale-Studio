package fr.ialocale.mobile;

import android.animation.ValueAnimator;
import android.graphics.drawable.GradientDrawable;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

/** A trailing dot in the turn's overlay. It never changes line breaks,
 * selectable text or accessibility output. No repeating animation. */
final class ReplyCursor implements ViewTreeObserver.OnPreDrawListener {
    private final TextView answer;
    private final ViewGroup turn;
    private final View dot;
    private final int size;
    private boolean dirty,fade,visible,fading;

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

    void advance(boolean endOfBurst){
        dirty=true;
        fade=endOfBurst;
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
        if(fading)dot.animate().cancel();
        dot.setTranslationX(answer.getLeft()+x);
        dot.setTranslationY(answer.getTop()+y);
        visible=true;
        dot.setAlpha(.85f);
        fading=fade&&ValueAnimator.areAnimatorsEnabled();
        if(fading)
            dot.animate().alpha(0f).setDuration(100).start();
        return true;
    }

    void hide(){
        dirty=false;
        if(!visible)return;
        visible=false;
        if(fading)dot.animate().cancel();
        fading=false;
        dot.setAlpha(0f);
    }

    void close(){
        hide();
        ViewTreeObserver observer=answer.getViewTreeObserver();
        if(observer.isAlive())observer.removeOnPreDrawListener(this);
        turn.getOverlay().remove(dot);
    }
}
