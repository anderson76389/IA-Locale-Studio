package fr.ialocale.mobile;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/** Edge-to-edge backgrounds, safe controls and one application of insets. */
final class MobileInsets {
    private MobileInsets(){}
    static void install(Window w,View root,int left,int top,int right,int bottom){
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS|WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        w.setStatusBarColor(Color.TRANSPARENT);w.setNavigationBarColor(Color.TRANSPARENT);
        if(Build.VERSION.SDK_INT>=29){w.setStatusBarContrastEnforced(false);w.setNavigationBarContrastEnforced(false);}
        if(Build.VERSION.SDK_INT>=28){
            WindowManager.LayoutParams lp=w.getAttributes();
            lp.layoutInDisplayCutoutMode=Build.VERSION.SDK_INT>=30?WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS:WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        if(Build.VERSION.SDK_INT>=30){
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController controller=w.getInsetsController();
            if(controller!=null){
                int flags=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(MobileChrome.light?flags:0,flags);
            }
        }else{
            int flags=View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if(MobileChrome.light)flags|=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            w.getDecorView().setSystemUiVisibility(flags);
        }
        apply(root,left,top,right,bottom);
    }

    /** Apply safe padding without reconfiguring the host window. In
     * particular, opening a drawer during a touch must not change its
     * window attributes or interrupt the active input stream. */
    static void apply(View root,int left,int top,int right,int bottom){
        root.setFitsSystemWindows(false);
        root.setPadding(left,top,right,bottom);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            int l,t,r,b;
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                l=safe.left;t=safe.top;r=safe.right;b=safe.bottom;
            }else{
                l=insets.getSystemWindowInsetLeft();t=insets.getSystemWindowInsetTop();
                r=insets.getSystemWindowInsetRight();b=insets.getSystemWindowInsetBottom();
            }
            int pl=left+l,pt=top+t,pr=right+r,pb=bottom+b;
            if(v.getPaddingLeft()!=pl||v.getPaddingTop()!=pt||v.getPaddingRight()!=pr||v.getPaddingBottom()!=pb)
                v.setPadding(pl,pt,pr,pb);
            return insets;
        });
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){v.requestApplyInsets();}
            @Override public void onViewDetachedFromWindow(View v){}
        });
        if(root.isAttachedToWindow())root.requestApplyInsets();
    }
}
