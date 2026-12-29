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
    static void circle(Button button,int fill){
        Context c=button.getContext();
        GradientDrawable face=round(c,24,fill);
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
        if(inverse)circle(b,TEXT);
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
    static View row(Context c,String glyph,int tone,String title,String description,Runnable action){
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
        row.addView(settingIcon(c,glyph,tone),badge);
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
    /** One colour per settings section, so a page never mixes them. */
    static final int TONE_ASSISTANT=0,TONE_AI=1,TONE_APP=2,TONE_WORKSHOP=3;
    static int toneInk(int tone){
        switch(tone){
            case TONE_AI:return light?0xff285f74:0xff9ed5eb;
            case TONE_APP:return light?0xff236b50:0xffa0daba;
            case TONE_WORKSHOP:return light?0xff80520c:0xfff0cc91;
            default:return PRIMARY;
        }
    }
    static int toneFill(int tone){
        switch(tone){
            case TONE_AI:return light?0xffd0e7f1:0xff243b48;
            case TONE_APP:return light?0xffd0ebdd:0xff253c34;
            case TONE_WORKSHOP:return light?0xfff6e3c4:0xff493b2c;
            default:return light?0xffe0d6f4:0xff41385c;
        }
    }
    /** Section-tinted pictograms shared by all settings screens. Red is
     * reserved for actions that delete or stop something. */
    static View settingIcon(Context c,String glyph,int tone){
        boolean danger="trash".equals(glyph)||"stop".equals(glyph);
        View view=ornament(c,glyph,danger?(light?0xff9e3f47:0xffffb2b7):toneInk(tone),
            danger?(light?0xfff5d9dd:0xff482e35):toneFill(tone));
        view.setTag("settings-icon:"+glyph);
        return view;
    }
    /** Cards stay distinguishable from the sheet that holds them. */
    static int sheetCard(){return light?0xffffffff:SURFACE==0xff141414?0xff222128:CONTAINER;}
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
    // Absolute M, L, C and Z commands on the 24-unit grid. The gear is
    // original; the other outlines come from Lucide (assets/licenses).
    private static String outlineData(String glyph){
        switch(glyph){
            case "settings":return "M10.24 4.92L10.45 2.22L13.55 2.22L13.76 4.92C14.47 5.09 15.14 5.37 15.77 5.75L17.82 3.99L20.01 6.18L18.25 8.23C18.63 8.86 18.91 9.53 19.08 10.24L21.78 10.45L21.78 13.55L19.08 13.76C18.91 14.47 18.63 15.14 18.25 15.77L20.01 17.82L17.82 20.01L15.77 18.25C15.14 18.63 14.47 18.91 13.76 19.08L13.55 21.78L10.45 21.78L10.24 19.08C9.53 18.91 8.86 18.63 8.23 18.25L6.18 20.01L3.99 17.82L5.75 15.77C5.37 15.14 5.09 14.47 4.92 13.76L2.22 13.55L2.22 10.45L4.92 10.24C5.09 9.53 5.37 8.86 5.75 8.23L3.99 6.18L6.18 3.99L8.23 5.75C8.86 5.37 9.53 5.09 10.24 4.92L10.24 4.92ZM15.1 12C15.1 13.71 13.71 15.1 12 15.1C10.29 15.1 8.9 13.71 8.9 12C8.9 10.29 10.29 8.9 12 8.9C13.71 8.9 15.1 10.29 15.1 12Z";
            case "memory":return "M12 18L12 5M15 13C13.22 12.48 12 10.85 12 9C12 10.85 10.78 12.48 9 13M17.71 6.29C18.24 5.18 18.04 3.86 17.2 2.96C16.35 2.05 15.05 1.76 13.9 2.21C12.75 2.66 12 3.77 12 5C12 3.77 11.25 2.66 10.1 2.21C8.95 1.76 7.65 2.05 6.8 2.96C5.96 3.86 5.76 5.18 6.29 6.29M18 5.12C19.19 5.43 20.17 6.27 20.66 7.39C21.16 8.52 21.1 9.81 20.52 10.9M18 18C19.81 18 21.4 16.78 21.87 15.04C22.33 13.29 21.57 11.44 20 10.54M19.97 17.48C20.16 18.96 19.51 20.42 18.29 21.27C17.07 22.13 15.47 22.23 14.15 21.54C12.83 20.85 12 19.49 12 18C12 19.49 11.17 20.85 9.85 21.54C8.53 22.23 6.93 22.13 5.71 21.27C4.49 20.42 3.84 18.96 4.03 17.48M6 18C4.19 18 2.6 16.78 2.13 15.04C1.67 13.29 2.43 11.44 4 10.54M6 5.12C4.81 5.43 3.83 6.27 3.34 7.39C2.84 8.52 2.9 9.81 3.48 10.89";
            case "ram":return "M12 12L12 10M12 18L12 16M16 12L16 10M16 18L16 16M2 11L3.5 11M20 18L20 16M20.5 11L22 11M4 18L4 16M8 12L8 10M8 18L8 16M4 6L20 6C21.1 6 22 6.9 22 8L22 14C22 15.1 21.1 16 20 16L4 16C2.9 16 2 15.1 2 14L2 8C2 6.9 2.9 6 4 6Z";
            case "paste":return "M12 14L20 14M16 4L18 4C19.1 4 20 4.9 20 6L20 8.37M17 17L20 14L17 11M8 4L6 4C4.9 4 4 4.9 4 6L4 20C4 21.1 4.9 22 6 22L18 22C19.1 22 20 21.1 20 20L20 19.63M9 2L15 2C15.55 2 16 2.45 16 3L16 5C16 5.55 15.55 6 15 6L9 6C8.45 6 8 5.55 8 5L8 3C8 2.45 8.45 2 9 2Z";
            default:return "M15.39 4.39C15.65 4.65 16.02 4.74 16.37 4.65C16.72 4.55 16.99 4.27 17.07 3.92C17.36 2.72 18.47 1.91 19.7 2.01C20.92 2.1 21.9 3.08 21.99 4.3C22.09 5.53 21.28 6.64 20.08 6.93C19.73 7.02 19.45 7.28 19.35 7.63C19.26 7.98 19.35 8.36 19.61 8.61L21.29 10.29C22.24 11.24 22.24 12.76 21.29 13.71L19.61 15.39C19.35 15.65 18.98 15.74 18.63 15.65C18.28 15.55 18.01 15.27 17.93 14.92C17.64 13.72 16.53 12.91 15.3 13.01C14.08 13.1 13.1 14.08 13.01 15.3C12.91 16.53 13.72 17.64 14.92 17.93C15.27 18.02 15.55 18.28 15.65 18.63C15.74 18.98 15.65 19.36 15.39 19.61L13.71 21.29C12.76 22.24 11.24 22.24 10.29 21.29L8.61 19.61C8.35 19.35 7.98 19.26 7.63 19.35C7.28 19.45 7.01 19.73 6.93 20.08C6.64 21.28 5.53 22.09 4.3 21.99C3.08 21.9 2.1 20.92 2.01 19.7C1.91 18.47 2.72 17.36 3.92 17.07C4.27 16.98 4.55 16.72 4.65 16.37C4.74 16.02 4.65 15.64 4.39 15.39L2.71 13.71C1.76 12.76 1.76 11.24 2.71 10.29L4.39 8.61C4.65 8.35 5.02 8.26 5.37 8.35C5.72 8.45 5.99 8.73 6.07 9.08C6.36 10.28 7.47 11.09 8.7 10.99C9.92 10.9 10.9 9.92 10.99 8.7C11.09 7.47 10.28 6.36 9.08 6.07C8.73 5.98 8.45 5.72 8.35 5.37C8.26 5.02 8.35 4.64 8.61 4.39L10.29 2.71C11.24 1.76 12.76 1.76 13.71 2.71L15.39 4.39Z";
        }
    }
    private static final java.util.HashMap<String,Path> outlines=new java.util.HashMap<>();
    private static Path outline(String glyph){
        Path known=outlines.get(glyph);
        if(known!=null)return known;
        Path path=new Path();
        for(String step:outlineData(glyph).split("(?=[MLCZ])")){
            if(step.isEmpty())continue;
            if(step.charAt(0)=='Z'){path.close();continue;}
            String[] text=step.substring(1).trim().split(" ");
            float[] v=new float[text.length];
            for(int i=0;i<v.length;i++)v[i]=Float.parseFloat(text[i]);
            if(step.charAt(0)=='M')path.moveTo(v[0],v[1]);
            else if(step.charAt(0)=='L')path.lineTo(v[0],v[1]);
            else path.cubicTo(v[0],v[1],v[2],v[3],v[4],v[5]);
        }
        outlines.put(glyph,path);
        return path;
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
                case "settings":case "memory":case "plugin":case "ram":case "paste":
                    canvas.drawPath(outline(glyph),p);break;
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
                case "skills":
                    canvas.drawRoundRect(5,3,19,21,2.5f,2.5f,p);poly(canvas,8,7,10,9,13,6);line(canvas,8,13,16,13);line(canvas,8,17,14,17);break;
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
