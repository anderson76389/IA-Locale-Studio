package fr.ialocale.mobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Pinned native banner. Rendering does not perform I/O or schedule downloads. */
final class UpdateBanner extends LinearLayout {
    private final TextView title,detail;
    private final Button primary,later,check;
    private final ProgressBar progress;
    private final Context context;
    private boolean compact=false;
    UpdateBanner(Context c,Runnable action,Runnable dismiss){
        super(c);context=c;
        setOrientation(VERTICAL);
        setPadding(dp(12),dp(10),dp(10),dp(10));
        setBackground(MobileChrome.round(c,24,MobileChrome.SELECTED));
        setVisibility(GONE);
        LinearLayout top=new LinearLayout(c);top.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams iconParams=new LayoutParams(dp(40),dp(40));iconParams.setMarginEnd(dp(10));
        top.addView(MobileChrome.ornament(c,"download",MobileChrome.PRIMARY,MobileChrome.CONTAINER_HIGH),iconParams);
        LinearLayout labels=new LinearLayout(c);labels.setOrientation(VERTICAL);
        title=new TextView(c);title.setTextColor(MobileChrome.TEXT);title.setTextSize(15);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        detail=MobileChrome.caption(c,"",12);detail.setMaxLines(3);
        labels.addView(title);labels.addView(detail);
        top.addView(labels,new LayoutParams(0,-2,1));
        check=MobileChrome.icon(c,"update","Vérifier les mises à jour",false,v->action.run());
        top.addView(check,new LayoutParams(dp(48),dp(48)));
        later=MobileChrome.icon(c,"close","Ignorer cette version",false,v->dismiss.run());
        top.addView(later,new LayoutParams(dp(48),dp(48)));
        addView(top,new LayoutParams(-1,-2));
        progress=new ProgressBar(c,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);progress.setProgressTintList(ColorStateList.valueOf(MobileChrome.PRIMARY));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(MobileChrome.CONTAINER_HIGH));
        progress.setVisibility(GONE);
        LayoutParams bar=new LayoutParams(-1,dp(5));bar.topMargin=dp(4);bar.bottomMargin=dp(5);addView(progress,bar);
        primary=MobileChrome.textButton(c,"Télécharger la mise à jour",v->action.run());
        MobileChrome.configure(primary,MobileChrome.PRIMARY,MobileChrome.ON_PRIMARY,20);primary.setTextSize(14);
        addView(primary,new LayoutParams(-1,dp(48)));
    }
    private int dp(int value){return MobileChrome.dp(context,value);}
    void renderStatus(String message,boolean enabled){
        setVisibility(VISIBLE);
        if(!compact){
            compact=true;setPadding(dp(10),dp(2),dp(6),dp(2));
            setBackground(MobileChrome.round(context,20,MobileChrome.SURFACE));
        }
        if(!"Mises à jour".contentEquals(title.getText()))title.setText("Mises à jour");
        if(!message.contentEquals(detail.getText()))detail.setText(message);
        check.setVisibility(VISIBLE);check.setEnabled(enabled);
        later.setVisibility(GONE);primary.setVisibility(GONE);progress.setVisibility(GONE);
    }
    void render(boolean visible,String version,String state,String message,int percent,boolean enabled){
        if(!visible){setVisibility(GONE);return;}
        setVisibility(VISIBLE);
        if(compact){
            compact=false;setPadding(dp(12),dp(10),dp(10),dp(10));
            setBackground(MobileChrome.round(context,24,MobileChrome.SELECTED));
        }
        check.setVisibility(GONE);later.setVisibility(VISIBLE);primary.setVisibility(VISIBLE);
        boolean downloading="downloading".equals(state),verifying="verifying".equals(state),ready="ready".equals(state);
        String heading=ready?"Mise à jour téléchargée":downloading?"Téléchargement de Claude":verifying?"Vérification de la mise à jour":"Mise à jour disponible";
        if(!heading.contentEquals(title.getText()))title.setText(heading);
        String sub="Claude "+version+(message.isEmpty()?"":" · "+message);
        if(!sub.contentEquals(detail.getText()))detail.setText(sub);
        progress.setVisibility(downloading?VISIBLE:GONE);progress.setProgress(Math.max(0,Math.min(100,percent)));
        String text=downloading?"Annuler le téléchargement":verifying?"Vérification…":ready?"Installer la mise à jour":"incompatible".equals(state)?"Voir la mise à jour":"Télécharger la mise à jour";
        if(!text.contentEquals(primary.getText()))primary.setText(text);
        primary.setEnabled(downloading||(!verifying&&enabled));
        later.setEnabled(!downloading&&!verifying);
    }
}
