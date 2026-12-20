package fr.ialocale.mobile;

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
    private boolean dirty,visible;
    // Keep one steady dot while tokens arrive. Expire it after a quiet
    // period without animating alpha on every frame between snapshots.
    private final Runnable expire=this::hide;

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

    void advance(){
        dirty=true;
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
        if(!visible){
            dot.setAlpha(.85f);
            visible=true;
        }
        answer.removeCallbacks(expire);
        answer.postDelayed(expire,320);
        return true;
    }

    void hide(){
        dirty=false;
        if(!visible)return;
        visible=false;
        answer.removeCallbacks(expire);
        dot.setAlpha(0f);
    }

    void close(){
        hide();
        ViewTreeObserver observer=answer.getViewTreeObserver();
        if(observer.isAlive())observer.removeOnPreDrawListener(this);
        turn.getOverlay().remove(dot);
    }
}
