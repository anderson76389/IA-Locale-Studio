package fr.ialocale.mobile;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;

/** A single-finger horizontal gesture, distinct from scrolling and long press. */
final class SwipeNavigation {
    static final String[] WORKSHOPS={"Texte","Code","Image","Vidéo","Musique"};
    private SwipeNavigation(){}
    static int index(String name){for(int i=0;i<WORKSHOPS.length;i++)if(WORKSHOPS[i].equals(name))return i;return -1;}
    static String neighbor(String current,int direction){
        int i=index(current),next=i-direction;
        return i>=0&&next>=0&&next<WORKSHOPS.length?WORKSHOPS[next]:current;
    }
    static boolean horizontal(float dx,float dy,float threshold){return Math.abs(dx)>=threshold&&Math.abs(dx)>Math.abs(dy)*1.5f;}
    interface Region {boolean allows(float x,float y);}
    interface Action {void swipe(int direction,float startX);}
    static boolean contains(View view,float x,float y){
        if(view==null||!view.isShown())return false;
        int[] location=new int[2];view.getLocationOnScreen(location);
        return x>=location[0]&&x<location[0]+view.getWidth()&&y>=location[1]&&y<location[1]+view.getHeight();
    }
    static final class Surface extends LinearLayout {
        private Region region;private Action action;
        private final float slop,minimum;
        private float startX,startY,rawX;
        private long startTime;
        private boolean tracking,dragging;
        Surface(Context c){super(c);setOrientation(VERTICAL);
            slop=Math.max(ViewConfiguration.get(c).getScaledTouchSlop()*2f,MobileChrome.dp(c,16));
            minimum=MobileChrome.dp(c,64);
        }
        void gestures(Region region,Action action){this.region=region;this.action=action;}
        private void begin(MotionEvent e){
            startX=e.getX();startY=e.getY();rawX=e.getRawX();startTime=e.getEventTime();
            dragging=false;tracking=region!=null&&region.allows(e.getRawX(),e.getRawY());
        }
        private boolean detect(MotionEvent e){
            if(!tracking||e.getPointerCount()!=1)return false;
            float dx=e.getX()-startX,dy=e.getY()-startY;
            if(e.getEventTime()-startTime>ViewConfiguration.getLongPressTimeout()||
                Math.abs(dy)>slop&&Math.abs(dy)>=Math.abs(dx)){tracking=false;return false;}
            if(horizontal(dx,dy,slop)){dragging=true;return true;}
            return false;
        }
        @Override public boolean onInterceptTouchEvent(MotionEvent e){
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:begin(e);return false;
                case MotionEvent.ACTION_POINTER_DOWN:tracking=false;dragging=false;return false;
                case MotionEvent.ACTION_MOVE:return dragging||detect(e);
                case MotionEvent.ACTION_UP:case MotionEvent.ACTION_CANCEL:tracking=false;return false;
                default:return false;
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:return tracking||super.onTouchEvent(e);
                case MotionEvent.ACTION_MOVE:if(!dragging)detect(e);return dragging||tracking||super.onTouchEvent(e);
                case MotionEvent.ACTION_POINTER_DOWN:tracking=false;dragging=false;return true;
                case MotionEvent.ACTION_UP:
                    boolean consumed=dragging;
                    float dx=e.getX()-startX,dy=e.getY()-startY;
                    boolean commit=dragging&&horizontal(dx,dy,minimum);
                    dragging=false;tracking=false;
                    if(commit&&action!=null)action.swipe(dx>0?1:-1,rawX);
                    return consumed||super.onTouchEvent(e);
                case MotionEvent.ACTION_CANCEL:
                    boolean was=dragging;dragging=false;tracking=false;return was||super.onTouchEvent(e);
                default:return dragging||super.onTouchEvent(e);
            }
        }
    }
}
