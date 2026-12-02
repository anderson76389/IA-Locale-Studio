package fr.ialocale.mobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/** Independent native implementation of a compact, tonal chat interface. */
final class MobileChrome {
    static final int BACKGROUND=0xff121417;
    static final int SURFACE=0xff191c22;
    static final int CONTAINER=0xff22262e;
    static final int CONTAINER_HIGH=0xff2b303a;
    static final int TEXT=0xffe6e5ec;
    static final int MUTED=0xffaeb2c0;
    static final int PRIMARY=0xffc7b9f4;
    static final int ON_PRIMARY=0xff2c2342;
    static final int SELECTED=0xff39334b;
    private MobileChrome(){}
    static int dp(Context c,float n){return Math.round(c.getResources().getDisplayMetrics().density*n);}
    static GradientDrawable round(Context c,int radius,int color){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;
    }
    static Drawable ripple(Context c,int color,int radius){
        return new RippleDrawable(ColorStateList.valueOf(0x24ffffff),round(c,radius,color),round(c,radius,Color.WHITE));
    }
    static void configure(Button b,int color,int ink,int radius){
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(ink);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(b.getContext(),12),0,dp(b.getContext(),12),0);
        b.setMinimumWidth(0);b.setMinWidth(0);b.setMinimumHeight(dp(b.getContext(),48));b.setMinHeight(dp(b.getContext(),48));
        b.setBackgroundTintList(null);
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setBackground(ripple(b.getContext(),color,radius));
    }
    static Button textButton(Context c,String label,View.OnClickListener listener){
        Button b=new Button(c);configure(b,CONTAINER,TEXT,24);b.setText(label);b.setOnClickListener(listener);return b;
    }
    static Button icon(Context c,String glyph,String description,boolean primary,View.OnClickListener listener){
        Button b=new Icon(c,glyph,primary?ON_PRIMARY:TEXT);
        configure(b,primary?PRIMARY:Color.TRANSPARENT,primary?ON_PRIMARY:TEXT,26);
        b.setPadding(0,0,0,0);
        b.setContentDescription(description);
        b.setOnClickListener(listener);return b;
    }
    static TextView caption(Context c,String text,int size){
        TextView v=new TextView(c);v.setText(text);v.setTextSize(size);v.setTextColor(MUTED);return v;
    }
    private static final class Icon extends Button {
        private final String glyph;
        private final int ink;
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Icon(Context c,String glyph,int ink){super(c);this.glyph=glyph;this.ink=ink;setText("");}
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);
            float side=dp(getContext(),24), scale=side/24f;
            int save=canvas.save();
            canvas.translate((getWidth()-side)/2f,(getHeight()-side)/2f);
            canvas.scale(scale,scale);
            p.setColor(ink);p.setAlpha(isEnabled()?255:90);p.setStrokeWidth(1.9f);
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);
            switch(glyph){
                case "menu":
                    line(canvas,4,6,20,6);line(canvas,4,12,17,12);line(canvas,4,18,20,18);break;
                case "plus":
                    line(canvas,12,5,12,19);line(canvas,5,12,19,12);break;
                case "back":
                    line(canvas,5,12,20,12);poly(canvas,12,5,5,12,12,19);break;
                case "send":
                    line(canvas,12,20,12,4);poly(canvas,5,11,12,4,19,11);break;
                case "attach":
                    Path path=new Path();
                    path.moveTo(8,13);path.lineTo(15,6);path.cubicTo(19,2,23,7,19,11);
                    path.lineTo(10,20);path.cubicTo(5,25,0,18,4,14);path.lineTo(13,5);
                    canvas.drawPath(path,p);break;
                case "settings":
                    line(canvas,4,7,20,7);line(canvas,4,17,20,17);
                    p.setStyle(Paint.Style.FILL);canvas.drawCircle(9,7,3,p);canvas.drawCircle(15,17,3,p);break;
                case "chevron":
                    poly(canvas,8,5,15,12,8,19);break;
                default:
                    line(canvas,5,12,19,12);break;
            }
            canvas.restoreToCount(save);
        }
        private void line(Canvas c,float x,float y,float x2,float y2){c.drawLine(x,y,x2,y2,p);}
        private void poly(Canvas c,float... xy){Path path=new Path();path.moveTo(xy[0],xy[1]);for(int i=2;i<xy.length;i+=2)path.lineTo(xy[i],xy[i+1]);c.drawPath(path,p);}
    }
}
