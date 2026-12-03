package fr.ialocale.mobile;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;

/** Tracks a single finger in screen coordinates, even while the target moves. */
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
    interface Drag {
        void begin(int direction,float startX);
        void move(float dx);
        void end(float dx,boolean commit);
    }
    static boolean contains(View view,float x,float y){
        if(view==null||!view.isShown())return false;
        int[] location=new int[2];view.getLocationOnScreen(location);
        return x>=location[0]&&x<location[0]+view.getWidth()&&y>=location[1]&&y<location[1]+view.getHeight();
    }

    static final class Surface extends LinearLayout {
        private Region region;private Drag action;
        private final float slop,minimum,flingDistance,flingSpeed;
        private float startX,startY;
        private long startTime;
        private int direction;
        private boolean tracking,dragging,consumed;
        Surface(Context c){super(c);setOrientation(VERTICAL);
            slop=Math.max(ViewConfiguration.get(c).getScaledTouchSlop()*2f,MobileChrome.dp(c,16));
            minimum=MobileChrome.dp(c,72);
            flingDistance=MobileChrome.dp(c,32);
            flingSpeed=MobileChrome.dp(c,500);
        }
        void gestures(Region region,Drag action){this.region=region;this.action=action;}
        private void begin(MotionEvent e){
            startX=e.getRawX();startY=e.getRawY();startTime=e.getEventTime();
            dragging=false;consumed=false;direction=0;
            tracking=region!=null&&action!=null&&region.allows(startX,startY);
        }
        private boolean detect(MotionEvent e){
            if(!tracking||e.getPointerCount()!=1)return false;
            float dx=e.getRawX()-startX,dy=e.getRawY()-startY;
            if(e.getEventTime()-startTime>ViewConfiguration.getLongPressTimeout()||
                Math.abs(dy)>slop&&Math.abs(dy)>=Math.abs(dx)){tracking=false;return false;}
            if(!horizontal(dx,dy,slop))return false;
            dragging=true;consumed=true;direction=dx>0?1:-1;
            action.begin(direction,startX);action.move(dx);
            return true;
        }
        private void move(MotionEvent e){
            if(dragging)action.move(e.getRawX()-startX);
            else detect(e);
        }
        private void finish(MotionEvent e,boolean cancel){
            if(dragging){
                float dx=e.getRawX()-startX,dy=e.getRawY()-startY;
                long elapsed=Math.max(1,e.getEventTime()-startTime);
                float speed=Math.abs(dx)*1000f/elapsed;
                boolean commit=!cancel&&dx*direction>0&&horizontal(dx,dy,flingDistance)&&
                    (Math.abs(dx)>=minimum||speed>=flingSpeed);
                dragging=false;tracking=false;action.end(dx,commit);
            }else tracking=false;
        }
        @Override public boolean onInterceptTouchEvent(MotionEvent e){
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:begin(e);return false;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if(dragging){finish(e,true);return true;}tracking=false;return consumed;
                case MotionEvent.ACTION_MOVE:return consumed||detect(e);
                case MotionEvent.ACTION_UP:case MotionEvent.ACTION_CANCEL:
                    if(dragging){finish(e,true);return true;}tracking=false;return consumed;
                default:return consumed;
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:return tracking||super.onTouchEvent(e);
                case MotionEvent.ACTION_MOVE:if(!consumed||dragging)move(e);return consumed||tracking||super.onTouchEvent(e);
                case MotionEvent.ACTION_POINTER_DOWN:finish(e,true);return consumed||super.onTouchEvent(e);
                case MotionEvent.ACTION_UP:
                    boolean handled=consumed;finish(e,false);consumed=false;return handled||super.onTouchEvent(e);
                case MotionEvent.ACTION_CANCEL:
                    boolean was=consumed;finish(e,true);consumed=false;return was||super.onTouchEvent(e);
                default:return consumed||super.onTouchEvent(e);
            }
        }
    }
}
