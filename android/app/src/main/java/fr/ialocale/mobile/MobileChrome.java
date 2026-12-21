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
import android.widget.LinearLayout;
import android.graphics.Typeface;
import android.widget.TextView;

/** Independent native implementation of a compact, tonal chat interface. */
final class MobileChrome {
    static int BACKGROUND=0xff212121,SURFACE=0xff303030,CONTAINER=0xff383838,
        CONTAINER_HIGH=0xff424242,TEXT=0xfff5f5f5,MUTED=0xffb4b4b4,
        PRIMARY=0xffc7b9f4,ON_PRIMARY=0xff2c2342,SELECTED=0xff39334b;
    static boolean light;
    static void applyTheme(String theme){
        light="light".equals(theme);
        boolean oled="oled".equals(theme);
        BACKGROUND=light?0xffffffff:oled?0xff000000:0xff212121;
        SURFACE=light?0xfff4f4f4:oled?0xff141414:0xff303030;
        CONTAINER=light?0xffeaeaea:oled?0xff121217:0xff383838;
        CONTAINER_HIGH=light?0xffdedede:oled?0xff1d1b24:0xff424242;
        TEXT=light?0xff212121:0xfff5f5f5;
        MUTED=light?0xff606060:0xffb4b4b4;
        PRIMARY=light?0xff60468e:0xffc7b9f4;
        ON_PRIMARY=light?0xffffffff:0xff2c2342;
        SELECTED=light?0xffeeeeee:oled?0xff202020:0xff343434;
    }
    static int rippleColor(){return light?0x2060468e:0x24ffffff;}
    static int separatorColor(){return light?0x19000000:0x20ffffff;}
    private MobileChrome(){}
    static int dp(Context c,float n){return Math.round(c.getResources().getDisplayMetrics().density*n);}
    static GradientDrawable round(Context c,int radius,int color){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;
    }
    static Drawable ripple(Context c,int color,int radius){
        return new RippleDrawable(ColorStateList.valueOf(rippleColor()),round(c,radius,color),round(c,radius,Color.WHITE));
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
    // Keep a full 48dp touch target around a smaller visual control.
    static void circle(Button button,int fill,boolean outline){
        Context c=button.getContext();
        GradientDrawable face=round(c,24,fill);
        if(outline)face.setStroke(Math.max(1,dp(c,1)),separatorColor());
        Drawable press=new RippleDrawable(ColorStateList.valueOf(
                fill==TEXT?(light?0x33ffffff:0x24000000):rippleColor()),face,round(c,24,Color.WHITE));
        button.setBackground(new android.graphics.drawable.InsetDrawable(press,dp(c,4)));
        button.setPadding(0,0,0,0);
    }
    static void styleSuggestion(Button button){
        configure(button,Color.TRANSPARENT,TEXT,24);
        button.setTextSize(14);
        Context c=button.getContext();
        GradientDrawable edge=round(c,24,Color.TRANSPARENT);
        edge.setStroke(Math.max(1,dp(c,1)),separatorColor());
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor()),edge,round(c,24,Color.WHITE)));
    }
    static Button textButton(Context c,String label,View.OnClickListener listener){
        Button b=new Button(c);configure(b,CONTAINER,TEXT,24);b.setText(label);b.setOnClickListener(listener);return b;
    }
    static Button icon(Context c,String glyph,String description,boolean primary,View.OnClickListener listener){
        boolean inverse="send".equals(glyph)||"stop".equals(glyph);
        int ink=inverse?BACKGROUND:primary?ON_PRIMARY:TEXT;
        Button b=new Icon(c,glyph,ink);
        configure(b,inverse?TEXT:primary?PRIMARY:Color.TRANSPARENT,ink,26);
        if(inverse)circle(b,TEXT,false);
        b.setTooltipText(description);
        b.setPadding(0,0,0,0);
        b.setContentDescription(description);
        b.setOnClickListener(listener);return b;
    }
    static TextView caption(Context c,String text,int size){
        TextView v=new TextView(c);v.setText(text);v.setTextSize(size);v.setTextColor(MUTED);return v;
    }
    static View ornament(Context c,String glyph,int color,int background){
        Button b=new Icon(c,glyph,color);
        configure(b,background,color,14);
        b.setPadding(0,0,0,0);b.setMinHeight(0);b.setMinimumHeight(0);
        b.setClickable(false);b.setFocusable(false);
        b.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return b;
    }

    /** Single accessible, touch-sized row. No separate clickable subtitle. */
    static View row(Context c,String glyph,String title,String description,Runnable action){
        LinearLayout row=new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c,12),dp(c,12),dp(c,10),dp(c,12));
        row.setMinimumHeight(dp(c,56));
        row.setBackground(action==null?round(c,18,Color.TRANSPARENT):ripple(c,Color.TRANSPARENT,18));
        row.setFocusable(true);row.setClickable(action!=null);
        row.setContentDescription(title);
        if(android.os.Build.VERSION.SDK_INT>=30&&!description.isEmpty())row.setStateDescription(description);
        if(action!=null)row.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams badge=new LinearLayout.LayoutParams(dp(c,34),dp(c,34));
        badge.setMarginEnd(dp(c,12));
        row.addView(settingIcon(c,glyph),badge);
        LinearLayout labels=new LinearLayout(c);labels.setOrientation(LinearLayout.VERTICAL);
        labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        TextView heading=new TextView(c);heading.setText(title);heading.setTextColor(TEXT);heading.setTextSize(15);
        heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        labels.addView(heading,new LinearLayout.LayoutParams(-1,-2));
        if(!description.isEmpty()){
            TextView detail=caption(c,description,12);detail.setPadding(0,dp(c,3),0,0);detail.setMaxLines(2);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            labels.addView(detail,new LinearLayout.LayoutParams(-1,-2));
        }
        row.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        if(action!=null)row.addView(ornament(c,"chevron",MUTED,Color.TRANSPARENT),new LinearLayout.LayoutParams(dp(c,30),dp(c,40)));
        return row;
    }
    /** Accent-tinted, vector pictograms shared by all settings screens. */
    static View settingIcon(Context c,String glyph){
        int ink=PRIMARY,fill=SELECTED;
        switch(glyph){
            case "cpu":case "gauge":case "bolt":case "test":
                ink=light?0xff285f74:0xff9ed5eb;fill=light?0xffd9ecf4:0xff243b48;break;
            case "shield":case "lock":case "storage":case "check":
                ink=light?0xff236b50:0xffa0daba;fill=light?0xffdaefe4:0xff253c34;break;
            case "skills":case "book":case "sparkles":case "sun":
                ink=light?0xff80520c:0xfff0cc91;fill=light?0xfff6e8d0:0xff493b2c;break;
            case "trash":case "stop":
                ink=light?0xff9e3f47:0xffffb2b7;fill=light?0xfff5e0e3:0xff482e35;break;
            default:break;
        }
        View view=ornament(c,glyph,ink,fill);
        view.setTag("settings-icon:"+glyph);
        return view;
    }
    static void leading(TextView target,String glyph,int color,int size){
        Symbol symbol=new Symbol(glyph,color);
        int side=dp(target.getContext(),size);
        symbol.setBounds(0,0,side,side);
        target.setCompoundDrawablesRelative(symbol,null,null,null);
        target.setCompoundDrawablePadding(dp(target.getContext(),9));
    }
    // Repeated reply actions share a small raster at the actual display
    // density. HWUI can batch these instead of replaying every vector path
    // in the chat on every scroll. Never retain a View or an Activity.
    private static final android.util.LruCache<String,android.graphics.Bitmap> actionCache=
        new android.util.LruCache<String,android.graphics.Bitmap>(256*1024){
            @Override protected int sizeOf(String key,android.graphics.Bitmap image){
                return image.getAllocationByteCount();
            }
        };
    private static final class Icon extends Button {
        private final Symbol symbol;
        private final boolean action;
        private android.graphics.Bitmap cached;
        Icon(Context c,String glyph,int ink){
            super(c);symbol=new Symbol(glyph,ink);setText("");
            action="copy".equals(glyph)||"edit".equals(glyph)||"refresh".equals(glyph)||"latest".equals(glyph);
        }
        @Override protected void onDraw(Canvas canvas){
            // The button background and ripple are drawn by View. These
            // controls have no label layout, only an accessible description.
            int side=dp(getContext(),action?20:24),x=(getWidth()-side)/2,y=(getHeight()-side)/2;
            if(action&&isEnabled()&&side>0&&side<=128){
                if(cached==null||cached.getWidth()!=side){
                    String key=symbol.glyph+":"+symbol.ink+":"+side;
                    cached=actionCache.get(key);
                    if(cached==null){
                        cached=android.graphics.Bitmap.createBitmap(side,side,android.graphics.Bitmap.Config.ARGB_8888);
                        cached.setDensity(android.graphics.Bitmap.DENSITY_NONE);
                        symbol.setBounds(0,0,side,side);
                        symbol.setAlpha(255);
                        symbol.draw(new Canvas(cached));
                        actionCache.put(key,cached);
                    }
                }
                canvas.drawBitmap(cached,x,y,null);
                return;
            }
            symbol.setBounds(x,y,x+side,y+side);
            symbol.setAlpha(isEnabled()||"send".equals(symbol.glyph)?255:90);
            symbol.draw(canvas);
        }
    }
    private static final class Symbol extends Drawable {
        private final String glyph;
        private final int ink;
        private int opacity=255;
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Symbol(String glyph,int ink){this.glyph=glyph;this.ink=ink;}
        @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
        @Override public void setAlpha(int alpha){opacity=alpha;}
        @Override public void setColorFilter(android.graphics.ColorFilter f){p.setColorFilter(f);}
        @Override public void draw(Canvas canvas){
            int save=canvas.save();
            canvas.translate(getBounds().left,getBounds().top);
            canvas.scale(getBounds().width()/24f,getBounds().height()/24f);
            p.setColor(ink);p.setAlpha(opacity);p.setStrokeWidth(1.8f);
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);
            switch(glyph){
                case "code-brackets":
                    poly(canvas,7,6,2,12,7,18);poly(canvas,17,6,22,12,17,18);line(canvas,14,4,10,20);break;
                case "menu":
                    line(canvas,3,8,21,8);line(canvas,3,16,15,16);break;
                case "compose":
                    poly(canvas,11,4,5,4,3,6,3,19,5,21,18,21,20,19,20,13);
                    poly(canvas,9,15,10,11,18,3,21,6,13,14,9,15);break;
                case "edit":
                    poly(canvas,4,20,5,15,17,3,21,7,9,19,4,20);
                    line(canvas,14,6,18,10);break;
                case "plus":
                    line(canvas,12,5,12,19);line(canvas,5,12,19,12);break;
                case "back":
                    line(canvas,5,12,20,12);poly(canvas,12,5,5,12,12,19);break;
                case "latest":
                    line(canvas,12,4,12,20);poly(canvas,5,13,12,20,19,13);break;
                case "send":
                    line(canvas,12,20,12,4);poly(canvas,5,11,12,4,19,11);break;
                case "add-file":
                    canvas.drawCircle(12,12,9,p);line(canvas,12,7,12,17);line(canvas,7,12,17,12);break;
                case "camera":
                    poly(canvas,3,7,7,7,9,4,15,4,17,7,21,7,21,20,3,20,3,7);
                    canvas.drawCircle(12,13,4,p);break;
                case "photo":
                    canvas.drawRoundRect(3,3,21,21,3,3,p);canvas.drawCircle(8,8,2,p);poly(canvas,4,18,10,12,13,15,17,10,21,15);break;
                case "video":
                    canvas.drawRoundRect(3,5,16,19,3,3,p);poly(canvas,16,10,21,7,21,17,16,14);break;
                case "music":
                    line(canvas,10,18,10,5);poly(canvas,10,5,20,3,20,15);
                    canvas.drawOval(4,16,10,21,p);canvas.drawOval(14,13,20,18,p);break;
                case "attach":
                    Path path=new Path();
                    path.moveTo(8,13);path.lineTo(15,6);path.cubicTo(19,2,23,7,19,11);
                    path.lineTo(10,20);path.cubicTo(5,25,0,18,4,14);path.lineTo(13,5);
                    canvas.drawPath(path,p);break;
                case "settings":
                    line(canvas,4,7,20,7);line(canvas,4,17,20,17);
                    p.setStyle(Paint.Style.FILL);canvas.drawCircle(9,7,3,p);canvas.drawCircle(15,17,3,p);break;
                case "chevron":
                    poly(canvas,9,6,15,12,9,18);break;
                case "download":
                    line(canvas,12,3,12,15);poly(canvas,7,10,12,15,17,10);
                    poly(canvas,4,16,4,21,20,21,20,16);break;
                case "refresh":
                    canvas.drawArc(4,4,20,20,-55,285,false,p);poly(canvas,20,3,20,9,14,9);break;
                case "close":
                    line(canvas,6,6,18,18);line(canvas,18,6,6,18);break;
                case "check":
                    poly(canvas,5,12,10,17,20,7);break;
                case "cpu":
                    canvas.drawRoundRect(6,6,18,18,3,3,p);
                    canvas.drawRoundRect(9,9,15,15,1,1,p);
                    for(int i=8;i<=16;i+=4){line(canvas,i,3,i,6);line(canvas,i,18,i,21);line(canvas,3,i,6,i);line(canvas,18,i,21,i);}break;
                case "database":
                    canvas.drawOval(4,3,20,10,p);line(canvas,4,6.5f,4,17);line(canvas,20,6.5f,20,17);
                    canvas.drawArc(4,13.5f,20,20.5f,0,180,false,p);canvas.drawArc(4,8,20,15,0,180,false,p);break;
                case "shield":
                    poly(canvas,12,3,20,6,20,12,18,17,12,21,6,17,4,12,4,6,12,3);
                    poly(canvas,8,12,11,15,16,9);break;
                case "info":
                    canvas.drawCircle(12,12,9,p);line(canvas,12,11,12,17);p.setStyle(Paint.Style.FILL);canvas.drawCircle(12,7,1.3f,p);break;
                case "folder":
                    poly(canvas,3,19,3,6,10,6,12,9,21,9,21,19,3,19);break;
                case "search":
                    canvas.drawCircle(10,10,6,p);line(canvas,15,15,20,20);break;
                case "mic":
                    canvas.drawRoundRect(9,3,15,14,3,3,p);canvas.drawArc(6,7,18,18,0,180,false,p);line(canvas,12,18,12,22);line(canvas,9,22,15,22);break;
                case "globe":
                    canvas.drawCircle(12,12,9,p);canvas.drawOval(8,3,16,21,p);line(canvas,3,12,21,12);break;
                case "memory":
                    // Two mirrored lobes and a central neural junction.
                    Path brain=new Path();brain.moveTo(12,5);brain.cubicTo(8,1,4,5,5,9);brain.cubicTo(1,11,3,16,6,16);brain.cubicTo(5,21,10,23,12,18);brain.cubicTo(14,23,19,21,18,16);brain.cubicTo(21,16,23,11,19,9);brain.cubicTo(20,5,16,1,12,5);brain.close();canvas.drawPath(brain,p);
                    line(canvas,12,5,12,18);poly(canvas,7,9,10,11,7,14);poly(canvas,17,9,14,11,17,14);break;
                case "skills":
                    canvas.drawRoundRect(5,3,19,21,2.5f,2.5f,p);poly(canvas,8,7,10,9,13,6);line(canvas,8,13,16,13);line(canvas,8,17,14,17);break;
                case "plugin":
                    Path puzzle=new Path();puzzle.moveTo(4,4);puzzle.lineTo(9,4);puzzle.cubicTo(8,0,15,0,14,4);puzzle.lineTo(20,4);puzzle.lineTo(20,9);puzzle.cubicTo(24,8,24,15,20,14);puzzle.lineTo(20,20);puzzle.lineTo(15,20);puzzle.cubicTo(16,16,9,16,10,20);puzzle.lineTo(4,20);puzzle.lineTo(4,14);puzzle.cubicTo(8,15,8,8,4,9);puzzle.close();canvas.drawPath(puzzle,p);break;
                case "palette":
                    Path palette=new Path();palette.moveTo(13,21);palette.cubicTo(3,22,0,13,4,7);palette.cubicTo(10,-1,22,3,21,12);palette.cubicTo(20,16,15,13,14,16);palette.cubicTo(12,19,16,20,13,21);palette.close();canvas.drawPath(palette,p);
                    p.setStyle(Paint.Style.FILL);for(float[] dot:new float[][]{{7,9},{12,6},{17,9},{6,14}})canvas.drawCircle(dot[0],dot[1],1.45f,p);break;
                case "browser":
                    canvas.drawRoundRect(3,4,21,20,3,3,p);line(canvas,3,9,21,9);p.setStyle(Paint.Style.FILL);canvas.drawCircle(6.5f,6.6f,1,p);canvas.drawCircle(9.8f,6.6f,1,p);p.setStyle(Paint.Style.STROKE);poly(canvas,8,13,6,15,8,17);poly(canvas,16,13,18,15,16,17);break;
                case "update":
                    canvas.drawArc(3,3,21,21,-45,180,false,p);canvas.drawArc(3,3,21,21,135,180,false,p);
                    poly(canvas,21,2,21,8,15,8);poly(canvas,3,22,3,16,9,16);break;
                case "sun":
                    canvas.drawCircle(12,12,4.7f,p);for(int i=0;i<8;i++){double a=i*Math.PI/4;line(canvas,(float)(12+7.5*Math.cos(a)),(float)(12+7.5*Math.sin(a)),(float)(12+10.2*Math.cos(a)),(float)(12+10.2*Math.sin(a)));}break;
                case "moon":
                    Path moon=new Path();moon.moveTo(13,3);moon.cubicTo(5,3,2,10,5,16);moon.cubicTo(8,23,18,22,21,14);moon.cubicTo(14,17,8,9,13,3);moon.close();canvas.drawPath(moon,p);break;
                case "oled":
                    canvas.drawRoundRect(5,2.5f,19,21.5f,3,3,p);canvas.drawRoundRect(8,6,16,16,1.3f,1.3f,p);p.setStyle(Paint.Style.FILL);canvas.drawCircle(12,19,1,p);break;
                case "calculator":
                    canvas.drawRoundRect(5,2.5f,19,21.5f,2,2,p);canvas.drawRoundRect(8,6,16,9,1,1,p);p.setStyle(Paint.Style.FILL);for(int x=8;x<=16;x+=4)for(int y=13;y<=18;y+=5)canvas.drawCircle(x,y,1,p);break;
                case "calendar":
                    canvas.drawRoundRect(3,5,21,21,3,3,p);line(canvas,3,10,21,10);line(canvas,8,3,8,7);line(canvas,16,3,16,7);p.setStyle(Paint.Style.FILL);canvas.drawCircle(8,14,1.3f,p);canvas.drawCircle(12,14,1.3f,p);canvas.drawCircle(16,14,1.3f,p);canvas.drawCircle(8,18,1.3f,p);break;
                case "text":
                    line(canvas,4,5,20,5);line(canvas,12,5,12,19);line(canvas,8,19,16,19);line(canvas,4,5,4,8);line(canvas,20,5,20,8);break;
                case "trash":
                    line(canvas,4,6,20,6);poly(canvas,9,6,9,3,15,3,15,6);poly(canvas,6,6,7,21,17,21,18,6);line(canvas,10,10,10.5f,17);line(canvas,14,10,13.5f,17);break;
                case "file":
                    poly(canvas,5,3,14,3,19,8,19,21,5,21,5,3);poly(canvas,14,3,14,8,19,8);line(canvas,8,13,16,13);line(canvas,8,17,15,17);break;
                case "import":
                    poly(canvas,5,3,14,3,19,8,19,21,5,21,5,15);poly(canvas,14,3,14,8,19,8);line(canvas,2,12,13,12);poly(canvas,9,8,13,12,9,16);break;
                case "copy":
                    canvas.drawRoundRect(8,8,21,21,2,2,p);poly(canvas,16,5,16,3,3,3,3,16,5,16);break;
                case "link":
                    canvas.drawArc(3,7,13,17,45,270,false,p);canvas.drawArc(11,7,21,17,225,270,false,p);line(canvas,9,12,15,12);break;
                case "play":
                    poly(canvas,7,3,20,12,7,21,7,3);break;
                case "stop":
                    p.setStyle(Paint.Style.FILL);canvas.drawRoundRect(5,5,19,19,2,2,p);break;
                case "external":
                    poly(canvas,13,3,21,3,21,11);line(canvas,21,3,10,14);poly(canvas,10,4,4,4,4,20,20,20,20,14);break;
                case "gauge":
                    canvas.drawArc(3,4,21,22,180,180,false,p);line(canvas,3,13,3,18);line(canvas,21,13,21,18);line(canvas,12,13,17,8);canvas.drawCircle(12,13,1.5f,p);line(canvas,6,18,18,18);break;
                case "bolt":
                    poly(canvas,13,2,5,13,11,13,10,22,19,10,13,10,13,2);break;
                case "test":
                    poly(canvas,9,3,15,3,15,10,20,19,19,21,5,21,4,19,9,10,9,3);line(canvas,7,15,17,15);break;
                case "storage":
                    canvas.drawRoundRect(3,5,21,19,3,3,p);line(canvas,3,14,21,14);p.setStyle(Paint.Style.FILL);canvas.drawCircle(7,16.5f,1,p);canvas.drawCircle(11,16.5f,1,p);break;
                case "chat":
                    poly(canvas,3,4,21,4,21,17,10,17,5,21,5,17,3,17,3,4);line(canvas,7,8,17,8);line(canvas,7,12,15,12);break;
                case "lock":
                    canvas.drawRoundRect(5,10,19,21,3,3,p);canvas.drawArc(8,2,16,15,180,180,false,p);line(canvas,8,8.5f,8,10);line(canvas,16,8.5f,16,10);line(canvas,12,14,12,17);break;
                case "book":
                    poly(canvas,3,5,8,4,12,7,16,4,21,5,21,19,16,18,12,21,8,18,3,19,3,5);line(canvas,12,7,12,21);break;
                case "sparkles":
                    poly(canvas,12,3,14,9,20,11,14,13,12,20,10,13,4,11,10,9,12,3);line(canvas,20,3,20,7);line(canvas,18,5,22,5);break;
                default:
                    canvas.drawCircle(12,12,8,p);line(canvas,12,11,12,16);p.setStyle(Paint.Style.FILL);canvas.drawCircle(12,8,1,p);break;
            }
            canvas.restoreToCount(save);
        }
        private void line(Canvas c,float x,float y,float x2,float y2){c.drawLine(x,y,x2,y2,p);}
        private void poly(Canvas c,float... xy){Path path=new Path();path.moveTo(xy[0],xy[1]);for(int i=2;i<xy.length;i+=2)path.lineTo(xy[i],xy[i+1]);c.drawPath(path,p);}
    }
}
