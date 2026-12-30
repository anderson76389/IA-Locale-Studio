package fr.ialocale.mobile;
import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.Context;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.*;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
public final class MainActivity extends Activity {
    private static final int PICK=40;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(job->new Thread(()->{
        try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);}
        catch(SecurityException ignored){}
        job.run();
    },"Claude-worker"));
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private final AtomicBoolean cacheReleaseQueued=new AtomicBoolean();
    private final AtomicBoolean streamScheduled=new AtomicBoolean();
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile boolean foreground;
    private volatile boolean streamAccepting;
    private int revealInterval;
    private long previewRevision;
    private ScrollView chatScroll;
    private boolean fingerOnChat,scrollLogged;
    private final InferencePolicy.Motion motion=new InferencePolicy.Motion();
    private volatile boolean parkedStream;
    private boolean catchUpStream;
    private void wakeStream(){
        if(!parkedStream)return;
        catchUpStream=true;
        parkedStream=false;
        signalStream();
    }
    private void prioritizeScroll(){
        if(activeStream==null)return;
        // An entire drag and its fling share one idle callback. No token
        // delivery, cursor animation or Choreographer polling during motion.
        long now=android.os.SystemClock.uptimeMillis();
        if(motion.moved(now))reserveFrameNative(90);
        if(!scrollPending){
            scrollPending=true;
            // Do not pay for a pending reveal on the first frame of a
            // gesture. resumeAfterScroll drains the retained text.
            if(streamScheduled.getAndSet(false))frames.removeFrameCallback(streamTick);
            if(replyCursor!=null)replyCursor.hide();
            ui.postDelayed(resumeAfterScroll,motion.delay(now));
        }
    }
    private volatile boolean scrollPending;
    private final Runnable resumeAfterScroll=new Runnable(){
        @Override public void run(){
            long remaining=motion.delay(android.os.SystemClock.uptimeMillis());
            if(remaining>0){ui.postDelayed(this,remaining);return;}
            scrollPending=false;
            if(activeStream!=null&&foreground&&!isDestroyed()){
                catchUpStream=true;
                parkedStream=false;
                signalStream();
            }
        }
    };
    private void resetMotion(){
        if(scrollPending)ui.removeCallbacks(resumeAfterScroll);
        scrollPending=false;
        motion.reset();
    }
    private long scrollEpoch;
    private android.view.ViewTreeObserver.OnPreDrawListener scrollFollow;
    private ResponseBuffer activeStream;
    private TextView liveAnswer;
    private ReplyCursor replyCursor;
    private String submittedDraft="";
    private boolean streamShown;
    private final android.graphics.Rect visibleAnswer=new android.graphics.Rect();
    private final Runnable expireCache = this::releaseModelSoon;
    // Post from the worker straight to the main choreographer. Merge chunks
    // until the next display frame instead of forcing an extra layout mid-frame.
    private final android.view.Choreographer frames=android.view.Choreographer.getInstance();
    private final android.view.Choreographer.FrameCallback streamTick=this::streamFrame;
    private void streamFrame(long frameTime){
        streamScheduled.set(false);
        if(foreground && !scrollPending && activeStream!=null && !isDestroyed()){
            drainStream(frameTime);
        }
    }

    // Called from JNI's worker via ResponseBuffer. No polling and at most
    // one pending UI delivery, even if rendering is temporarily delayed.
    private void signalStream(){
        if(streamAccepting&&!parkedStream&&!scrollPending&&foreground&&streamScheduled.compareAndSet(false,true)){
            // JNI already coalesces snapshots. A second 180 ms gate makes
            // the text stall when delivery narrowly misses a refresh.
            frames.postFrameCallback(streamTick);
        }
    }
    // Metadata requests are independent of inference. Only an explicit
    // download/installation reserves the normal operation worker.
    private final ExecutorService updateChecks=Executors.newSingleThreadExecutor();
    private UpdateBanner updateBanner;
    private ReleaseUpdate.Offer availableUpdate;
    private String stagedUpdateVersion="",updatePhase="",updateError="",activeUpdateVersion="";
    private String installedVersion="";
    private int updatePercent;
    private boolean checkingUpdate,manualUpdateCheck;
    private long nextAutomaticCheck=0;
    private String updateCheckError="",installedCertificate="";
    private boolean updateMetadataRead,updateChecked,updateWasOnline;
    private ConnectivityManager.NetworkCallback updateNetworkCallback;
    private final Runnable updateTick=()->{if(foreground&&!isDestroyed())requestUpdateCheck(false);};
    private final Runnable updateNetworkTick=()->{
        if(!foreground||isDestroyed())return;
        if(this.connection!=null)refreshNetwork();
        boolean online=hasInternetRoute();
        if(online&&!updateWasOnline&&!checkingUpdate)nextAutomaticCheck=0;
        updateWasOnline=online;
        requestUpdateCheck(false);
    };
    private boolean nativeReady=false,busy=false, code=false;
    private Personalization personal;
    private boolean reopenAppearance;
    private String chosenTheme;
    private static final int IMPORT_SKILL=45,IMPORT_PLUGIN=46;
    private LocalWebServer webServer;
    private volatile long webSession;
    private volatile LocalWebServer pendingWebServer;
    private boolean webBusy;
    private ResponseBuffer webStream;
    private String webId="",webState="",webKind="",webPrompt="",webAnswer="",webMessage="";
    private File webOutput;
    private final java.util.Map<String,String> webThreads=new java.util.HashMap<>();
    private TextView state, modelLabel, output, connection;
    private EditText prompt;
    private final java.util.concurrent.atomic.AtomicBoolean pauseModel = new java.util.concurrent.atomic.AtomicBoolean();
    private Button pauseTransfer;
    private Button run, stop, pick, download, textTab, codeTab;
    private File model;
    private Conversations conversations;
    private String thread;
    private LinearLayout messages;
    private Button olderMessages;
    private static final int CHAT_PAGE_SIZE=24;
    private long oldestMessage=Long.MAX_VALUE,conversationRevision;
    private boolean loadingConversation;
    private TextView brand, conversationTitle, welcomeTitle, welcomeDetail;
    private Button suggestion,alternative;
    private LinearLayout emptyState;
    private FrameLayout activitySurface;
    private SwipeNavigation.Surface chatSurface,drawer;
    private View drawerScrim;
    private Runnable drawerCleanup;
    private android.animation.ValueAnimator drawerMotion;
    private float drawerOffset,drawerDragOrigin;
    private int drawerWidth;
    private boolean chatDragToHistory,chatDragLogged,drawerDragLogged;
    private String chatDragDestination;
    private android.window.OnBackInvokedCallback drawerBackCallback;
    private String workshop="Texte";
    private final java.util.Map<String,String> inactiveThreads=new java.util.HashMap<>();
    private final java.util.Map<String,String> inactiveDrafts=new java.util.HashMap<>();
    private boolean returningPage;
    private Button attachmentButton;
    private TextView updateSettingsStatus;
    private View updateOfferRow;
    private android.app.Dialog updateSettingsDialog;
    private static final int CAPTURE_PHOTO=47;
    private File cameraCapture;
    private final java.util.Map<String,Button> tabs=new java.util.LinkedHashMap<>();
    private File currentMedia,exporting;
    private ImageView imagePreview;
    private VideoView videoPreview;
    private Button saveMedia,playMedia;
    private android.media.MediaPlayer player;
    private String category(){return workshop;}
    private boolean media(){return !("Texte".equals(workshop)||"Code".equals(workshop));}
    private File creation(String id){return new File(new File(getFilesDir(),"creations"),id);}
    private void preview(File file){
        final long revision=++previewRevision;
        currentMedia=file;if(player!=null){player.release();player=null;}videoPreview.stopPlayback();
        videoPreview.setVisibility(View.GONE);imagePreview.setImageDrawable(null);imagePreview.setVisibility(View.GONE);
        playMedia.setVisibility(View.GONE);saveMedia.setVisibility(file==null?View.GONE:View.VISIBLE);
        if(file==null)return;
        if(file.getName().endsWith(".png")){
            // Decode away from the render thread; discard stale previews
            // when the user changes conversation before decoding finishes.
            worker.execute(()->{
                android.graphics.Bitmap bitmap=android.graphics.BitmapFactory.decodeFile(file.getPath());
                ui.post(()->{
                    if(isDestroyed()||revision!=previewRevision){
                        if(bitmap!=null)bitmap.recycle();
                        return;
                    }
                    if(bitmap==null){state.setText("Image indisponible.");return;}
                    imagePreview.setImageBitmap(bitmap);imagePreview.setVisibility(View.VISIBLE);
                });
            });
        }else{
            playMedia.setVisibility(View.VISIBLE);
            if(file.getName().endsWith(".mp4")){videoPreview.setVisibility(View.VISIBLE);videoPreview.setVideoPath(file.getPath());videoPreview.seekTo(1);}
        }
    }
    private void play(){
        if(currentMedia==null)return;
        if(currentMedia.getName().endsWith(".mp4")){videoPreview.seekTo(0);videoPreview.start();return;}
        if(player!=null){player.release();player=null;}
        try{
            android.media.MediaPlayer next=new android.media.MediaPlayer();
            player=next;
            next.setDataSource(currentMedia.getPath());
            next.setOnPreparedListener(p->{if(player==p&&!isDestroyed()&&foreground)p.start();});
            next.setOnErrorListener((p,what,extra)->{
                if(player==p){player=null;p.release();state.setText("Lecture impossible.");}
                return true;
            });
            next.prepareAsync();
        }catch(Exception e){
            if(player!=null){player.release();player=null;}
            state.setText("Lecture impossible · "+e.getMessage());
        }
    }
    private void export(){
        if(currentMedia==null||busy)return;
        exporting=currentMedia;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(workshop.equals("Image")?"image/png":workshop.equals("Vidéo")?"video/mp4":"audio/wav");
        i.putExtra(Intent.EXTRA_TITLE,workshop+"-"+thread+"."+MediaWorkshop.extension(workshop));startActivityForResult(i,43);
    }
    private String display(File f){return getPreferences(0).getString("name-"+f.getName(),f.getName());}
    private void searchable(LinearLayout list,String hint,LinearLayout... groups){
        EditText search=new EditText(this);
        search.setSingleLine();search.setTextSize(15);search.setHint(hint);
        search.setTextColor(MobileChrome.TEXT);search.setHintTextColor(MobileChrome.MUTED);
        search.setMinHeight(dp(48));search.setPadding(dp(16),0,dp(16),0);
        search.setBackground(MobileChrome.round(this,24,MobileChrome.CONTAINER));
        list.setFocusableInTouchMode(true);list.requestFocus();
        list.addView(search,0,new LinearLayout.LayoutParams(-1,-2));
        TextView empty=label("Aucun résultat",15);empty.setVisibility(View.GONE);list.addView(empty);
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence t,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable t){}
            public void onTextChanged(CharSequence t,int a,int b,int c){
                String query=searchKey(t.toString().trim());
                boolean any=false;
                for(LinearLayout group:groups){
                    boolean visible=false;
                    for(int i=0;i<group.getChildCount();i+=2){
                        View item=group.getChildAt(i);
                        boolean match=searchKey(String.valueOf(item.getTag())).contains(query);
                        item.setVisibility(match?View.VISIBLE:View.GONE);
                        if(i>0)group.getChildAt(i-1).setVisibility(visible&&match?View.VISIBLE:View.GONE);
                        visible|=match;
                    }
                    int state=visible?View.VISIBLE:View.GONE;
                    group.setVisibility(state);list.getChildAt(list.indexOfChild(group)-1).setVisibility(state);
                    any|=visible;
                }
                empty.setVisibility(any?View.GONE:View.VISIBLE);
            }
        });
    }
    private static String searchKey(String value){
        return java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}+","").toLowerCase(java.util.Locale.ROOT);
    }

    private File[] installedModels(){
        File[] files=new File(getFilesDir(),"models").listFiles(f->f.isFile()&&f.getName().endsWith(".gguf"));
        if(files==null)return new File[0];
        java.util.Arrays.sort(files,java.util.Comparator.comparing(this::display,String.CASE_INSENSITIVE_ORDER));
        return files;
    }

    private void useModel(File file,String name){
        if(!file.isFile())return;
        if(!file.equals(model))releaseModelSoon();
        android.content.SharedPreferences prefs=getPreferences(0);
        android.content.SharedPreferences.Editor edit=prefs.edit();
        if(name!=null)edit.putString("name-"+file.getName(),name);
        // Keep the first installation as the initial choice for untouched
        // workshops. Explicit changes affect only the current workshop.
        if(!prefs.contains("model"))edit.putString("model",file.getName());
        edit.putString(modelKey(workshop),file.getName()).apply();
        model=file;
    }

    private void chooseInstalled(File file){
        if(busy)return;
        if(!file.isFile()){state.setText("Modèle indisponible sur cet appareil.");return;}
        useModel(file,null);
        refresh();
        state.setText("Modèle sélectionné pour "+workshop+".");
    }

    private void models(){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page("Modèles installés",false,list,this::showModelSettings);
        File[] files=installedModels();
        if(files.length==0){
            LinearLayout empty=group(list,"Aucun modèle installé");
            row(empty,"search","Bibliothèque Hugging Face","Découvrir des modèles",()->{dialog.dismiss();showCatalog();});
            row(empty,"import","Importer un modèle GGUF","Choisir un fichier local",()->{dialog.dismiss();pick.performClick();});
        }else{
            android.app.ActivityManager.MemoryInfo memory=new android.app.ActivityManager.MemoryInfo();
            android.app.ActivityManager manager=(android.app.ActivityManager)getSystemService(Context.ACTIVITY_SERVICE);
            if(manager!=null)manager.getMemoryInfo(memory);
            LinearLayout installed=group(list,"Modèles sur cet appareil"+(memory.availMem>0?" · "+(memory.availMem/1048576)+" Mio de RAM libres":""));
            for(File f:files){
                String info=(f.length()/1048576)+" Mio"+(f.equals(model)?" · Sélectionné":"");
                if(!f.equals(model)&&memory.availMem>0&&f.length()>memory.availMem-memory.threshold)
                    info+=" · RAM limitée";
                row(installed,f.equals(model)?"check":"database",display(f),info,()->{dialog.dismiss();showInstalledModel(f);});
            }
            if(files.length>1)searchable(list,"Rechercher un modèle",installed);
        }
        showFullPage(dialog);
    }

    private void showInstalledModel(File file){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page("Modèle local",false,list,this::models);
        LinearLayout info=group(list,"Modèle");
        TextView title=label(display(file),19);title.setPadding(dp(16),dp(14),dp(16),dp(4));info.addView(title);
        TextView size=MobileChrome.caption(this,(file.length()/1048576)+" Mio · GGUF",13);
        size.setPadding(dp(16),0,dp(16),dp(14));info.addView(size);
        LinearLayout actions=group(list,"Gestion");
        row(actions,"check","Utiliser ce modèle","Pour l’atelier "+workshop+" sur Android",()->{
            dialog.dismiss();
            chooseInstalled(file);
        });
        row(actions,"trash","Supprimer définitivement","Retirer le fichier du stockage local",()->{
            new android.app.AlertDialog.Builder(this).setTitle("Supprimer le modèle ?")
                .setMessage(display(file)+" sera supprimé. Les conversations restent disponibles.")
                .setNegativeButton("Annuler",null).setPositiveButton("Supprimer",(a,b)->{
                    dialog.dismiss();busy=true;cancelled.set(false);refresh();stop.setEnabled(false);
                    state.setText("Suppression du modèle…");
                    worker.execute(()->{
                        if(nativeReady)releaseNativeCache();
                        boolean removed=file.delete();
                        ui.post(()->{
                            if(isDestroyed())return;
                            if(removed){
                                android.content.SharedPreferences prefs=getPreferences(0);
                                android.content.SharedPreferences.Editor edit=prefs.edit();
                                if(file.getName().equals(prefs.getString("model","")))edit.remove("model");
                                for(String kind:SwipeNavigation.WORKSHOPS){
                                    String key=modelKey(kind);
                                    if(file.getName().equals(prefs.getString(key,"")))edit.putString(key,"");
                                }
                                edit.remove("name-"+file.getName()).apply();
                                restoreWorkshopModel();
                            }
                            finishJob(removed?"Modèle supprimé.":"Suppression impossible.");
                            models();
                        });
                    });
                }).show();
        });
        showFullPage(dialog);
    }
    private void newConversation() {
        conversationRevision++;
        loadingConversation=false;
        oldestMessage=Long.MAX_VALUE;
        clearFollow();
        if(olderMessages!=null)olderMessages.setVisibility(View.GONE);
        thread = null;
        preview(null);
        output.setText("");
        messages.removeAllViews();
        prompt.setText("");
        state.setText("");
        conversationTitle.setText(workshop);
        updateWelcome();
        updateSendButton();
        if(chatScroll!=null)chatScroll.scrollTo(0,0);
    }

    private TextView addQuestion(String text){return addQuestion(text,-1);}
    private TextView addQuestion(String text,int index){
        TextView question=label(text,chatSize()-1);
        question.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        question.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        question.setTextIsSelectable(true);
        question.setLineSpacing(dp(2),1);
        question.setPadding(dp(16),dp(10),dp(16),dp(10));
        question.setBackground(MobileChrome.round(this,22,MobileChrome.SURFACE));
        LinearLayout.LayoutParams bubble=new LinearLayout.LayoutParams(-2,-2);
        bubble.gravity=android.view.Gravity.END;
        bubble.setMargins(dp(44),dp(16),0,dp(8));
        messages.addView(question,index,bubble);
        return question;
    }

    private int chatSize(){
        return getPreferences(0).getInt("chat-size",17);
    }

    private void composeAgain(String question,boolean regenerate){
        if(busy||loadingConversation)return;
        Runnable apply=()->{
            if(busy||loadingConversation)return;
            if(regenerate)newConversation();
            prompt.setText(question);
            prompt.setSelection(prompt.length());
            if(regenerate)start(false);
            else{
                prompt.requestFocus();
                prompt.post(()->((android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(prompt,0));
            }
        };
        if(!regenerate&&(prompt.length()==0||question.contentEquals(prompt.getText()))){apply.run();return;}
        new android.app.AlertDialog.Builder(this)
            .setMessage(regenerate?"Reposer cette demande seule dans une nouvelle discussion ? Le brouillon sera remplacé. L’original restera dans l’historique.":"Remplacer le brouillon actuel ?")
            .setNegativeButton("Annuler",null)
            .setPositiveButton(regenerate?"Régénérer":"Modifier",(d,i)->apply.run()).show();
    }

    // Keep streaming plain. Enable selection and formatting on completion.
    private static CharSequence formatReply(String value){
        if(!value.contains("```")&&!value.contains("#"))return value;
        android.text.SpannableStringBuilder out=new android.text.SpannableStringBuilder();
        boolean codeBlock=false;
        for(String line:value.split("\n",-1)){
            if(line.trim().startsWith("```")){codeBlock=!codeBlock;continue;}
            if(out.length()>0)out.append("\n");
            int offset=out.length();
            boolean title=!codeBlock&&line.matches("^#{1,4} .+");
            out.append(title?line.replaceFirst("^#{1,4} ",""):line);
            if(codeBlock&&out.length()>offset)
                out.setSpan(new android.text.style.TypefaceSpan("monospace"),offset,out.length(),33);
            if(title)out.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),offset,out.length(),33);
        }
        return out.length()==0?value:out;
    }

    private void displayReply(TextView answer,String value,CharSequence formatted){
        answer.setTag(value);
        if(!answer.isTextSelectable())answer.setTextIsSelectable(true);
        answer.setText(formatted);
        ((LinearLayout)answer.getParent()).getChildAt(1).setVisibility(View.VISIBLE);
    }

    private TextView addAnswer(String text,String question,int index){
        return addAnswer(text,question,index,formatReply(text));
    }
    private TextView addAnswer(String text,String question,int index,CharSequence formatted){
        TextView answer=label("",chatSize());
        answer.setLineSpacing(dp(4),1);
        answer.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        answer.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        LinearLayout turn=column(),tools=new LinearLayout(this);
        turn.addView(answer,new LinearLayout.LayoutParams(-1,-2));
        turn.addView(tools);
        tools.setVisibility(View.GONE);
        tools.setGravity(android.view.Gravity.CENTER_VERTICAL);
        tools.addView(MobileChrome.icon(this,"copy","Copier la réponse",false,v->{
            android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
            if(clipboard==null||answer.getTag()==null)return;
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Claude",answer.getTag().toString()));
            if(android.os.Build.VERSION.SDK_INT<33)Toast.makeText(this,"Réponse copiée",Toast.LENGTH_SHORT).show();
        }),new LinearLayout.LayoutParams(dp(48),dp(48)));
        tools.addView(MobileChrome.icon(this,"edit","Modifier",false,v->composeAgain(question,false)),
                new LinearLayout.LayoutParams(dp(48),dp(48)));
        if(!personal.handles(question))
            tools.addView(MobileChrome.icon(this,"refresh","Régénérer",false,v->composeAgain(question,true)),
                    new LinearLayout.LayoutParams(dp(48),dp(48)));
        messages.addView(turn,index);
        if(!text.isEmpty())displayReply(answer,text,formatted);
        return answer;
    }

    private void renderMessages(){
        conversationRevision++;
        loadingConversation=false;
        oldestMessage=Long.MAX_VALUE;
        messages.removeAllViews();
        olderMessages.setVisibility(View.GONE);
        updateWelcome();
        loadConversationPage(true);
    }

    private void loadConversationPage(boolean initial){
        if(thread==null||loadingConversation||isDestroyed())return;
        final String selectedThread=thread;
        final long revision=conversationRevision,before=initial?Long.MAX_VALUE:oldestMessage;
        final boolean mediaThread=media();
        loadingConversation=true;
        run.setEnabled(false);
        olderMessages.setEnabled(false);
        worker.execute(()->{
            try{
                Conversations.Page page=conversations.page(selectedThread,before,CHAT_PAGE_SIZE);
                // Parse long code blocks and headings off the UI thread, once per page.
                java.util.ArrayList<CharSequence> formatted=new java.util.ArrayList<>(page.turns.size());
                if(!mediaThread)for(Conversations.Turn turn:page.turns)formatted.add(formatReply(turn.answer));
                ui.post(()->{
                    if(isDestroyed()||revision!=conversationRevision||!selectedThread.equals(thread))return;
                    int oldHeight=chatScroll.getChildAt(0).getHeight(),oldY=chatScroll.getScrollY();
                    int index=0,replyIndex=0;
                    for(Conversations.Turn turn:page.turns){
                        addQuestion(turn.prompt,index++);
                        if(!mediaThread)addAnswer(turn.answer,turn.prompt,index++,formatted.get(replyIndex++));
                    }
                    android.util.Log.d("ClaudeUI","history page size="+page.turns.size()+" older="+page.hasOlder);
                    if(!page.turns.isEmpty())oldestMessage=page.turns.get(0).id;
                    if(page.title!=null)conversationTitle.setText(page.title);
                    olderMessages.setVisibility(page.hasOlder?View.VISIBLE:View.GONE);
                    olderMessages.setEnabled(page.hasOlder);
                    loadingConversation=false;
                    refresh();
                    if(initial&&page.turns.size()>1)followBottom(true);
                    else if(!initial){
                        clearFollow();
                        long epoch=scrollEpoch;
                        scrollFollow=()->{
                            clearFollow();
                            if(!isDestroyed()&&revision==conversationRevision&&epoch==scrollEpoch&&!fingerOnChat)
                                chatScroll.scrollTo(0,Math.max(0,oldY+chatScroll.getChildAt(0).getHeight()-oldHeight));
                            return true;
                        };
                        chatScroll.getViewTreeObserver().addOnPreDrawListener(scrollFollow);
                        chatScroll.invalidate();
                    }
                });
            }catch(Exception e){
                ui.post(()->{
                    if(isDestroyed()||revision!=conversationRevision||!selectedThread.equals(thread))return;
                    loadingConversation=false;
                    olderMessages.setEnabled(true);
                    // Permit a retry of the same initial page, not a new conversation.
                    if(initial)olderMessages.setVisibility(View.VISIBLE);
                    state.setText("Historique indisponible · "+e.getMessage());refresh();
                });
            }
        });
    }

    private boolean nearBottom(){
        if(chatScroll==null || chatScroll.getChildCount()==0)return false;
        int remaining=chatScroll.getChildAt(0).getHeight()-chatScroll.getHeight()-chatScroll.getScrollY();
        // Once the reader moves up, don't pull them down on the next line.
        return motion.follow(remaining,dp(96));
    }

    private void clearFollow(){
        if(scrollFollow!=null&&chatScroll!=null){
            android.view.ViewTreeObserver observer=chatScroll.getViewTreeObserver();
            if(observer.isAlive())observer.removeOnPreDrawListener(scrollFollow);
            scrollFollow=null;
        }
    }

    private void followBottom(boolean follow){
        if(!follow||chatScroll==null||fingerOnChat||scrollFollow!=null
                ||motion.delay(android.os.SystemClock.uptimeMillis())>0)return;
        long epoch=scrollEpoch;
        scrollFollow=()->{
            clearFollow();
            if(!isDestroyed()&&!fingerOnChat&&scrollEpoch==epoch&&chatScroll.getChildCount()>0)
                chatScroll.scrollTo(0,Math.max(0,chatScroll.getChildAt(0).getHeight()-chatScroll.getHeight()));
            return true;
        };
        chatScroll.getViewTreeObserver().addOnPreDrawListener(scrollFollow);
        // A live append already schedules a traversal.
        if(activeStream==null&&!chatScroll.isLayoutRequested())chatScroll.invalidate();
    }

    private void drainStream(long frameTime){
        if(activeStream==null || liveAnswer==null || cancelled.get())return;
        boolean follow=nearBottom();
        // A tall answer can still intersect the viewport while the last
        // line is completely off screen. Do not reflow it under the reader.
        if(!follow&&(!liveAnswer.getLocalVisibleRect(visibleAnswer)
                ||visibleAnswer.bottom<liveAnswer.getHeight()-liveAnswer.getLineHeight())){
            // The producer keeps buffering. Only a viewport change needs
            // to wake the main thread while the last line is hidden.
            if(replyCursor!=null)replyCursor.hide();
            parkedStream=true;
            return;
        }
        // Limit reflow on long paragraphs or a late frame. Scrolling and
        // the cursor keep the display cadence independently of text layout.
        boolean compact=System.nanoTime()-frameTime>8_000_000L
                ||liveAnswer.length()>=1024;
        // Deliver unread text in one traversal after a gesture. New tokens
        // resume their normal cadence, even on high-refresh displays.
        boolean pace=streamShown&&!fingerOnChat&&!catchUpStream;
        catchUpStream=false;
        String chunk=activeStream.nextFrame(frameTime,pace?revealInterval:0,compact);
        if(activeStream.hasTail())signalStream();
        if(chunk==null)return;
        int lines=liveAnswer.getLineCount();
        liveAnswer.append(chunk);
        if(replyCursor!=null&&!fingerOnChat)replyCursor.advance(frameTime,!activeStream.hasTail());
        if(!streamShown){
            streamShown=true;
            android.util.Log.d("ClaudeUI","response displayed progressively");
        }
        if(motion.pinned()&&chatScroll.canScrollVertically(1))followBottom(true);
        else if(liveAnswer.isLayoutRequested()||lines!=liveAnswer.getLineCount())followBottom(follow);
    }

    private void endStream(){
        streamAccepting=false;
        frames.removeFrameCallback(streamTick);
        streamScheduled.set(false);
        if(replyCursor!=null){replyCursor.close();replyCursor=null;}
        // Do not rebuild selection spans for a cancelled or removed view.
        if(liveAnswer==output&&output!=null)output.setTextIsSelectable(true);
        activeStream=null;
        parkedStream=false;resetMotion();
        liveAnswer=null;
    }

    private String performanceMode(){return InferencePolicy.normalize(getPreferences(0).getString("performance-mode","auto"));}
    private InferencePolicy inferencePolicy(){
        android.os.PowerManager pm=(android.os.PowerManager)getSystemService(Context.POWER_SERVICE);
        android.app.ActivityManager am=(android.app.ActivityManager)getSystemService(Context.ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo mem=new android.app.ActivityManager.MemoryInfo();
        if(am!=null)am.getMemoryInfo(mem);
        return InferencePolicy.choose(mem.lowMemory?InferencePolicy.ECO:performanceMode(),Runtime.getRuntime().availableProcessors(),
            pm!=null&&pm.isPowerSaveMode(),pm!=null&&android.os.Build.VERSION.SDK_INT>=29?pm.getCurrentThermalStatus():0);
    }
    private boolean canCache(File file,boolean creating,InferencePolicy policy){
        android.app.ActivityManager am=(android.app.ActivityManager)getSystemService(Context.ACTIVITY_SERVICE);
        if(am==null||file==null||!foreground||policy.cacheMs==0||creating)return false;
        android.app.ActivityManager.MemoryInfo info=new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(info);
        return policy.allowCache(file.length(),info.availMem,am.isLowRamDevice(),info.lowMemory,foreground,creating);
    }

    private void releaseModelSoon(){
        ui.removeCallbacks(expireCache);
        if(nativeReady&&!worker.isShutdown()&&cacheReleaseQueued.compareAndSet(false,true)){
            worker.execute(()->{
                try{releaseNativeCache();}
                finally{cacheReleaseQueued.set(false);}
            });
        }
    }

    private void scheduleCacheRelease(boolean retained){
        ui.removeCallbacks(expireCache);
        if(!retained)return;
        long delay=inferencePolicy().cacheMs;
        if(foreground&&!isDestroyed()&&delay>0)ui.postDelayed(expireCache,delay);
        else releaseModelSoon();
    }

    /** Existing history panel, in the same window as the chat, so it can be
     * exposed continuously under the user's finger instead of opening a
     * separate animated window after ACTION_UP. */
    private int historyWidth(){
        int width=activitySurface==null?0:activitySurface.getWidth();
        if(width<=0)width=getResources().getDisplayMetrics().widthPixels;
        return Math.max(dp(120),Math.min(dp(380),width-dp(40)));
    }
    private void stopDrawerMotion(){
        if(drawerMotion!=null){android.animation.ValueAnimator old=drawerMotion;drawerMotion=null;old.cancel();}
    }
    private void moveDrawer(float pixels){
        if(drawer==null)return;
        drawerOffset=Math.max(0,Math.min(drawerWidth,pixels));
        drawer.setTranslationX(drawerOffset-drawerWidth);
        if(drawerScrim!=null)drawerScrim.setAlpha(drawerWidth>0?.42f*drawerOffset/drawerWidth:0f);
    }
    private void hideKeyboard(){
        View focus=getCurrentFocus();
        android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE);
        if(focus!=null&&ime!=null)ime.hideSoftInputFromWindow(focus.getWindowToken(),0);
    }
    private void closeHistoryNow(){
        stopDrawerMotion();
        SwipeNavigation.Surface panel=drawer;
        if(panel==null)return;
        hideKeyboard();
        if(drawerCleanup!=null){drawerCleanup.run();drawerCleanup=null;}
        drawer=null;drawerOffset=0;
        if(android.os.Build.VERSION.SDK_INT>=33&&drawerBackCallback!=null){
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(drawerBackCallback);
            drawerBackCallback=null;
        }
        activitySurface.removeView(panel);
        if(drawerScrim!=null){activitySurface.removeView(drawerScrim);drawerScrim=null;}
        tabs.clear();
        chatSurface.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        chatSurface.requestFocus();
    }
    private void settleHistory(boolean open){
        if(drawer==null)return;
        stopDrawerMotion();
        final SwipeNavigation.Surface panel=drawer;
        float target=open?drawerWidth:0f;
        Runnable done=()->{
            if(drawer!=panel)return;
            if(open){moveDrawer(drawerWidth);panel.requestFocus();}
            else closeHistoryNow();
        };
        if(!android.animation.ValueAnimator.areAnimatorsEnabled()||Math.abs(drawerOffset-target)<1f){
            moveDrawer(target);done.run();return;
        }
        android.animation.ValueAnimator animation=android.animation.ValueAnimator.ofFloat(drawerOffset,target);
        drawerMotion=animation;
        animation.setDuration(Math.max(100,Math.min(240,(long)(240*Math.abs(target-drawerOffset)/Math.max(1,drawerWidth)))));
        animation.setInterpolator(new android.view.animation.DecelerateInterpolator(1.7f));
        animation.addUpdateListener(value->{if(drawer==panel)moveDrawer((Float)value.getAnimatedValue());});
        animation.addListener(new android.animation.AnimatorListenerAdapter(){
            @Override public void onAnimationEnd(android.animation.Animator value){
                if(drawerMotion!=animation)return;
                drawerMotion=null;done.run();
            }
        });
        animation.start();
    }
    private void history(){
        if(busy||loadingConversation)return;
        if(drawer==null)buildHistory();
        if(drawer!=null)settleHistory(true);
    }
    @Override public void onBackPressed(){
        if(drawer!=null){settleHistory(false);return;}
        super.onBackPressed();
    }
    private void buildHistory(){
        if(busy||loadingConversation||drawer!=null||activitySurface==null)return;
        SwipeNavigation.Surface panel=new SwipeNavigation.Surface(this);
        drawer=panel;
        GradientDrawable drawerSurface=MobileChrome.round(this,24,MobileChrome.light?0xfffafafa:MobileChrome.BACKGROUND==Color.BLACK?Color.BLACK:0xff181818);
        drawerSurface.setCornerRadii(new float[]{0,0,dp(24),dp(24),dp(24),dp(24),0,0});
        panel.setBackground(drawerSurface);
        MobileInsets.apply(panel,dp(16),dp(20),dp(16),dp(16));
        panel.setFocusableInTouchMode(true);
        LinearLayout drawerTop=new LinearLayout(this);
        drawerTop.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView drawerTitle=label("Conversations",21);
        drawerTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
        drawerTop.addView(drawerTitle,new LinearLayout.LayoutParams(0,-2,1));
        drawerTop.addView(MobileChrome.icon(this,"close","Fermer le menu",false,v->settleHistory(false)),
            new LinearLayout.LayoutParams(dp(48),dp(48)));
        panel.addView(drawerTop);
        EditText search = new EditText(this);
        search.setSingleLine();
        search.setHint("Rechercher une discussion");
        MobileChrome.leading(search,"search",MobileChrome.MUTED,19);
        search.setTextSize(15);
        search.setTextColor(MobileChrome.TEXT);
        search.setHintTextColor(MobileChrome.MUTED);
        search.setMinHeight(dp(48));
        search.setPadding(dp(14),dp(8),dp(14),dp(8));
        search.setBackground(MobileChrome.round(this,26,MobileChrome.CONTAINER));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1,-2);
        searchParams.setMargins(0,dp(10),0,dp(8));
        panel.addView(search, searchParams);
        panel.gestures((x,y)->!busy&&!SwipeNavigation.contains(search,x,y),new SwipeNavigation.Drag(){
            public void begin(int direction,float startX){stopDrawerMotion();drawerDragOrigin=drawerOffset;drawerDragLogged=false;}
            public void move(float dx){
                if(drawer!=panel)return;
                moveDrawer(drawerDragOrigin+Math.min(0,dx));
                if(!drawerDragLogged&&drawer.getTranslationX()<-dp(4)){
                    drawerDragLogged=true;
                    android.util.Log.d("ClaudeUI","touch-drag drawer-close translation="+Math.round(drawer.getTranslationX()));
                }
            }
            public void end(float dx,boolean commit){if(drawer==panel)settleHistory(!(commit&&dx<0));}
        });
        Button freshChat=button("Nouvelle discussion",v->{newConversation();closeHistoryNow();});
        MobileChrome.configure(freshChat,Color.TRANSPARENT,MobileChrome.TEXT,14);
        MobileChrome.leading(freshChat,"compose",MobileChrome.TEXT,21);
        freshChat.setGravity(android.view.Gravity.START|android.view.Gravity.CENTER_VERTICAL);
        panel.addView(freshChat,new LinearLayout.LayoutParams(-1,dp(50)));
        TextView spaces=MobileChrome.caption(this,"Ateliers",12);
        spaces.setPadding(dp(4),dp(14),0,dp(5));
        panel.addView(spaces);
        panel.addView(createWorkshopBar());
        select(workshop);
        TextView historyLabel=MobileChrome.caption(this,"Historique",12);
        historyLabel.setPadding(dp(4),dp(10),0,dp(6));
        panel.addView(historyLabel);
        FrameLayout results=new FrameLayout(this);
        ListView list=new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(4));
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        TextView noResults=label("Aucune discussion dans cet atelier",14);
        noResults.setGravity(android.view.Gravity.CENTER);
        results.addView(list,new FrameLayout.LayoutParams(-1,-1));
        results.addView(noResults,new FrameLayout.LayoutParams(-1,-1));
        panel.addView(results,new LinearLayout.LayoutParams(-1,0,1));
        final SwipeNavigation.Surface opened=drawer;
        final String historyCategory=category();
        final long[] queryRevision={0};
        java.util.ArrayList<String[]> filtered=new java.util.ArrayList<>();
        BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return filtered.size();}
            public Object getItem(int position){return filtered.get(position);}
            public long getItemId(int position){return position;}
            public View getView(int position,View convertView,android.view.ViewGroup parent){
                String[] row=filtered.get(position);
                Button item=convertView instanceof Button?(Button)convertView:button("",v->{});
                boolean selected=row[0].equals(thread);
                if(!java.util.Objects.equals(item.getTag(),selected)){
                    MobileChrome.configure(item,selected?MobileChrome.SELECTED:Color.TRANSPARENT,MobileChrome.TEXT,24);
                    item.setTag(selected);
                }
                boolean pinned=getPreferences(0).getBoolean("pin-"+row[0],false);
                item.setText(pinned?"★  "+row[1]:row[1]);
                item.setSingleLine();
                item.setMinHeight(dp(48));
                item.setEllipsize(android.text.TextUtils.TruncateAt.END);
                item.setGravity(android.view.Gravity.START|android.view.Gravity.CENTER_VERTICAL);
                item.setOnClickListener(v->{
                    newConversation();
                    thread=row[0];
                    renderMessages();
                    if(media())preview(new File(creation(thread),"creation."+MediaWorkshop.extension(workshop)));
                    closeHistoryNow();
                });
                item.setOnLongClickListener(v->{
                    new android.app.AlertDialog.Builder(MainActivity.this).setTitle(row[1])
                        .setMessage("Supprimer définitivement cette discussion ou modifier son épinglage ?")
                        .setNeutralButton(pinned?"Désépingler":"Épingler",(d,i)->{
                            if(drawer!=opened)return;
                            getPreferences(0).edit().putBoolean("pin-"+row[0],!pinned).apply();
                            filtered.remove(row);
                            filtered.add(0,row);
                            filtered.sort((a,b)->Boolean.compare(getPreferences(0).getBoolean("pin-"+b[0],false),
                                getPreferences(0).getBoolean("pin-"+a[0],false)));
                            notifyDataSetChanged();
                        })
                        .setNegativeButton("Annuler",null).setPositiveButton("Supprimer",(d,i)->{
                            final boolean removeMedia=media();
                            if(drawer!=opened)return;
                            closeHistoryNow();
                            busy=true;refresh();stop.setEnabled(false);
                            state.setText("Suppression de la discussion…");
                            worker.execute(()->{
                                String error=null;
                                try{
                                    if(removeMedia&&!Attachments.erase(creation(row[0])))
                                        throw new IOException("Suppression du fichier impossible.");
                                    conversations.remove(row[0]);
                                }catch(Exception e){error=e.getMessage();}
                                final String failure=error;
                                ui.post(()->{
                                    if(isDestroyed())return;
                                    if(failure==null)getPreferences(0).edit().remove("pin-"+row[0]).apply();
                                    if(failure==null&&row[0].equals(thread))newConversation();
                                    finishJob(failure==null?"Discussion supprimée.":"Suppression impossible · "+failure);
                                    history();
                                });
                            });
                        }).show();
                    return true;
                });
                return item;
            }
        };
        list.setAdapter(adapter);
        list.setEmptyView(noResults);
        Runnable filter=()->{
            final long query=++queryRevision[0];
            final String term=search.getText().toString().toLowerCase(java.util.Locale.ROOT);
            worker.execute(()->{
                java.util.ArrayList<String[]> matching=new java.util.ArrayList<>();
                String failure=null;
                try{
                    for(String[] row:conversations.list(historyCategory))
                        if(row[1].toLowerCase(java.util.Locale.ROOT).contains(term))matching.add(row);
                }catch(Exception e){failure=e.getMessage();}
                final String error=failure;
                ui.post(()->{
                    if(isDestroyed()||drawer!=opened||query!=queryRevision[0])return;
                    matching.sort((a,b)->Boolean.compare(getPreferences(0).getBoolean("pin-"+b[0],false),
                        getPreferences(0).getBoolean("pin-"+a[0],false)));
                    filtered.clear();filtered.addAll(matching);
                    noResults.setText(error!=null?"Historique indisponible":term.isEmpty()?"Aucune discussion dans cet atelier":"Aucun résultat");
                    adapter.notifyDataSetChanged();
                });
            });
        };
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){
                ++queryRevision[0];
                ui.removeCallbacks(filter);ui.postDelayed(filter,120);
            }
            public void afterTextChanged(android.text.Editable e){}
        });
        noResults.setText("Chargement…");
        filter.run();
        Button settings=button("Paramètres",v->{closeHistoryNow();showSettingsPage();});
        MobileChrome.configure(settings,Color.TRANSPARENT,MobileChrome.TEXT,14);
        MobileChrome.leading(settings,"settings",MobileChrome.TEXT,21);
        settings.setGravity(android.view.Gravity.START|android.view.Gravity.CENTER_VERTICAL);
        panel.addView(settings,new LinearLayout.LayoutParams(-1,dp(50)));
        drawerCleanup=()->ui.removeCallbacks(filter);
        hideKeyboard();
        drawerWidth=historyWidth();
        drawerScrim=new View(this);
        drawerScrim.setBackgroundColor(Color.BLACK);
        drawerScrim.setContentDescription("Fermer l’historique");
        drawerScrim.setFocusable(true);
        drawerScrim.setOnClickListener(v->settleHistory(false));
        activitySurface.addView(drawerScrim,new FrameLayout.LayoutParams(-1,-1));
        FrameLayout.LayoutParams bounds=new FrameLayout.LayoutParams(drawerWidth,-1,android.view.Gravity.LEFT|android.view.Gravity.TOP);
        activitySurface.addView(panel,bounds);
        chatSurface.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if(android.os.Build.VERSION.SDK_INT>=33){
            drawerBackCallback=()->settleHistory(false);
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,drawerBackCallback);
        }
        moveDrawer(0);
    }

    private static native byte[] generateNative(String path, byte[] input, int maxTokens, int threads, int batch, int poll, int snapshotMs, String grammar, String cacheKey, boolean keepModel, ResponseBuffer listener);
    private static native void releaseNativeCache();
    private static native void resetStop();
    private static native void reserveFrameNative(int millis);
    private static native void stopNative();
    private int dp(int x){return (int)(getResources().getDisplayMetrics().density*x+.5f);}
    private TextView label(String text,int size){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);
        t.setTextColor(MobileChrome.TEXT);t.setPadding(0,dp(8),0,dp(8));return t;
    }
    private Button button(String text,View.OnClickListener listener){return MobileChrome.textButton(this,text,listener);}
    @Override public void onCreate(Bundle savedState){
        chosenTheme=getPreferences(0).getString("theme","dark");
        MobileChrome.applyTheme(chosenTheme);
        setTheme("light".equals(chosenTheme)?R.style.ClaudeLightTheme:"oled".equals(chosenTheme)?R.style.ClaudeOledTheme:R.style.ClaudeTheme);
        super.onCreate(savedState);
        personal=new Personalization(this);
        try{System.loadLibrary("ialocale");nativeReady=true;}catch(LinkageError e){nativeReady=false;}
        conversations=new Conversations(this);
        activitySurface=new FrameLayout(this);
        // The window paints the opaque theme once, including the system insets.
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(MobileChrome.BACKGROUND));
        SwipeNavigation.Surface screen = new SwipeNavigation.Surface(this);
        chatSurface=screen;
        activitySurface.addView(screen,new FrameLayout.LayoutParams(-1,-1));
        activitySurface.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(drawer!=null&&r-l!=or-ol){
                float ratio=drawerWidth>0?drawerOffset/drawerWidth:1f;
                stopDrawerMotion();drawerWidth=historyWidth();
                drawer.getLayoutParams().width=drawerWidth;drawer.requestLayout();
                moveDrawer(drawerWidth*ratio);settleHistory(ratio>=.5f);
            }
        });
        screen.setPadding(0,dp(2),0,dp(2));
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Button historyButton=MobileChrome.icon(this,"menu","Historique",false,v->history());
        header.addView(historyButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        brand = label(getString(R.string.app_name), 18);
        brand.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
        LinearLayout identity=new LinearLayout(this);
        identity.setGravity(android.view.Gravity.CENTER_VERTICAL);
        identity.setPadding(dp(6),0,dp(6),0);
        identity.setBackground(MobileChrome.ripple(this,Color.TRANSPARENT,20));
        identity.setOnClickListener(v->showWorkshops());
        identity.setTooltipText("Changer d’atelier");
        identity.addView(brand);
        View arrow=MobileChrome.ornament(this,"chevron",MobileChrome.MUTED,Color.TRANSPARENT);
        arrow.setRotation(90);
        identity.addView(arrow,new LinearLayout.LayoutParams(dp(24),dp(24)));
        conversationTitle=label("Texte",12);
        conversationTitle.setSingleLine(true);
        conversationTitle.setTextColor(MobileChrome.MUTED);
        conversationTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        conversationTitle.setPadding(dp(10),dp(4),dp(10),dp(4));
        conversationTitle.setTextSize(13);
        identity.addView(conversationTitle,new LinearLayout.LayoutParams(-2,-2));
        header.addView(identity,new LinearLayout.LayoutParams(0,dp(48),1));
        Button fresh=MobileChrome.icon(this,"compose","Nouvelle discussion",false,v->{
            if (busy) return;
            newConversation();
        });
        fresh.setContentDescription("Nouvelle discussion");
        header.addView(fresh, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams headerParams=new LinearLayout.LayoutParams(-1,dp(56));
        headerParams.setMargins(dp(4),0,dp(4),0);screen.addView(header,headerParams);
        header.setPadding(dp(4),0,dp(4),0);
        installedVersion=ReleaseUpdate.current(this);
        updateBanner=new UpdateBanner(this,this::bannerAction,this::dismissUpdateBanner);
        LinearLayout.LayoutParams bannerParams=new LinearLayout.LayoutParams(-1,-2);
        bannerParams.setMargins(dp(6),dp(6),dp(6),0);
        screen.addView(updateBanner,bannerParams);
        modelLabel = label("", 14);
        modelLabel.setGravity(android.view.Gravity.CENTER_VERTICAL|android.view.Gravity.START);
        modelLabel.setMinHeight(dp(48));
        modelLabel.setTextColor(MobileChrome.TEXT);
        modelLabel.setBackground(MobileChrome.ripple(this,Color.TRANSPARENT,24));
        modelLabel.setPadding(dp(10),0,dp(10),0);
        modelLabel.setOnClickListener(v -> showModelMenu());
        modelLabel.setFocusable(true);
        modelLabel.setSingleLine();
        modelLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ScrollView scroll = new ScrollView(this){
            private float downY;
            private final int touchSlop=android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
            // Selectable children can consume DOWN. Observe dispatch without
            // stealing selection, clicks, nested scrolling or CANCEL.
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent event){
                int action=event.getActionMasked();
                if(action==android.view.MotionEvent.ACTION_DOWN){
                    scrollLogged=false;
                    downY=event.getY();
                    motion.releasePin();
                    fingerOnChat=true;scrollEpoch++;clearFollow();
                    prioritizeScroll();
                }
                // Renew before child dispatch, including the first MOVE
                // after a long press. Scroll changes still cover flings.
                if(action==android.view.MotionEvent.ACTION_MOVE&&fingerOnChat
                        &&!scrollPending&&activeStream!=null
                        &&Math.abs(event.getY()-downY)>touchSlop)prioritizeScroll();
                boolean handled=super.dispatchTouchEvent(event);
                if(!handled||action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)
                    fingerOnChat=false;
                return handled;
            }
            @Override public boolean onGenericMotionEvent(android.view.MotionEvent event){
                if(event.getActionMasked()==android.view.MotionEvent.ACTION_SCROLL)motion.releasePin();
                return super.onGenericMotionEvent(event);
            }
            @Override public boolean executeKeyEvent(android.view.KeyEvent event){
                motion.releasePin();
                return super.executeKeyEvent(event);
            }
            @Override public boolean performAccessibilityAction(int action,Bundle args){
                if(action==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        ||action==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    motion.releasePin();
                return super.performAccessibilityAction(action,args);
            }
        };
        chatScroll=scroll;
        scroll.setVerticalScrollBarEnabled(false);
        screen.gestures((x,y)->!busy&&!loadingConversation&&drawer==null&&SwipeNavigation.contains(chatScroll,x,y)&&!SwipeNavigation.contains(videoPreview,x,y),
            new SwipeNavigation.Drag(){
                public void begin(int direction,float startX){
                    chatScroll.animate().cancel();chatScroll.setAlpha(1f);chatScroll.setTranslationX(0f);
                    fingerOnChat=false;scrollEpoch++;clearFollow();
                    chatDragToHistory=direction>0&&(startX<dp(64)||"Texte".equals(workshop));
                    chatDragLogged=false;
                    chatDragDestination=chatDragToHistory?null:SwipeNavigation.neighbor(workshop,direction);
                    if(chatDragToHistory)buildHistory();
                }
                public void move(float dx){
                    if(chatDragToHistory){
                        moveDrawer(Math.max(0,dx));
                        if(!chatDragLogged&&drawer!=null&&drawerOffset>0&&drawerOffset<drawerWidth){
                            chatDragLogged=true;
                            android.util.Log.d("ClaudeUI","touch-drag drawer-open offset="+Math.round(drawerOffset)+" width="+drawerWidth);
                        }
                        return;
                    }
                    if(chatDragDestination==null)return;
                    int direction=Integer.compare(SwipeNavigation.index(workshop),SwipeNavigation.index(chatDragDestination));
                    float displacement=direction==0?dx*.16f:direction*Math.max(0,dx*direction);
                    chatScroll.setTranslationX(Math.max(-chatScroll.getWidth(),Math.min(chatScroll.getWidth(),displacement)));
                    if(!chatDragLogged&&Math.abs(chatScroll.getTranslationX())>dp(4)){
                        chatDragLogged=true;
                        android.util.Log.d("ClaudeUI","touch-drag workshop translation="+Math.round(chatScroll.getTranslationX()));
                    }
                }
                public void end(float dx,boolean commit){
                    if(chatDragToHistory){
                        if(drawer!=null)settleHistory(commit&&!busy&&!loadingConversation);
                    }else if(commit&&!busy&&!loadingConversation&&chatDragDestination!=null&&!workshop.equals(chatDragDestination)){
                        float remaining=Math.max(0,chatScroll.getWidth()-Math.abs(chatScroll.getTranslationX()));
                        select(chatDragDestination,remaining);
                    }else restoreChatPosition();
                    if(!commit)android.util.Log.d("ClaudeUI","touch-drag cancelled");
                    chatDragToHistory=false;chatDragDestination=null;
                }
            });
        scroll.setFillViewport(true);
        LinearLayout root = column();
        root.setPadding(dp(16),dp(8),dp(16),dp(10));
        scroll.addView(root);
        FrameLayout readingPane=new FrameLayout(this);
        readingPane.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        Button newest=MobileChrome.icon(this,"latest","Dernier message",false,v->{
            clearFollow();
            resetMotion();
            // The next buffered append can be taller than the viewport.
            // Keep the explicit jump anchored until the reader intervenes.
            if(activeStream!=null)motion.jump();
            scroll.scrollTo(0,Math.max(0,root.getHeight()-scroll.getHeight()));
            parkedStream=false;
            if(activeStream!=null){catchUpStream=true;signalStream();}
        });
        newest.setVisibility(View.INVISIBLE);
        MobileChrome.circle(newest,MobileChrome.CONTAINER_HIGH);
        newest.setElevation(0);
        FrameLayout.LayoutParams jumpParams=new FrameLayout.LayoutParams(dp(48),dp(48),
            android.view.Gravity.CENTER_HORIZONTAL|android.view.Gravity.BOTTOM);
        jumpParams.bottomMargin=dp(6);
        readingPane.addView(newest,jumpParams);
        final int readingSlop=dp(6),followDistance=dp(96);
        Runnable updateJump=()->{
            int remaining=root.getHeight()-scroll.getHeight()-scroll.getScrollY();
            int visibility=motion.follow(remaining,followDistance)?View.INVISIBLE:View.VISIBLE;
            if(newest.getVisibility()!=visibility)newest.setVisibility(visibility);
        };
        scroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->{
            if(activeStream!=null&&y!=oldY&&(fingerOnChat||motion.delay(android.os.SystemClock.uptimeMillis())>0)){
                motion.scroll(root.getHeight()-scroll.getHeight()-y,readingSlop);
                prioritizeScroll();
                if(fingerOnChat&&!scrollLogged){
                    scrollLogged=true;
                    android.util.Log.d("ClaudeUI","chat scrolled during inference");
                }
            }
            if(parkedStream&&!scrollPending&&y>oldY)wakeStream();
            updateJump.run();
        });
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(motion.pinned()&&!fingerOnChat&&b-t!=ob-ot)
                scroll.scrollTo(0,Math.max(0,b-t-scroll.getHeight()));
            updateJump.run();
        });
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            updateJump.run();
            if(b-t!=ob-ot||r-l!=or-ol)wakeStream();
        });
        screen.addView(readingPane,new LinearLayout.LayoutParams(-1,0,1));
        connection = label("", 11);
        connection.setTextColor(MobileChrome.MUTED);
        connection.setPadding(0,dp(3),0,0);
        connection.setGravity(android.view.Gravity.CENTER);
        state = label("", 13);
        state.setTextColor(MobileChrome.PRIMARY);
        state.setPadding(dp(8),dp(4),dp(8),dp(4));
        state.setVisibility(View.GONE);
        state.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence t,int a,int c,int f){}
            public void onTextChanged(CharSequence t,int a,int b,int c){state.setVisibility(t.length()==0?View.GONE:View.VISIBLE);}
            public void afterTextChanged(android.text.Editable e){}
        });
        root.addView(createWelcome(), new LinearLayout.LayoutParams(-1, 0, 1));
        output = label("", 17);
        output.setLineSpacing(dp(3), 1);
        output.setTextIsSelectable(true);
        olderMessages=button("Afficher les messages précédents",v->loadConversationPage(oldestMessage==Long.MAX_VALUE));
        olderMessages.setVisibility(View.GONE);
        root.addView(olderMessages,new LinearLayout.LayoutParams(-1,dp(48)));
        messages = column();
        root.addView(messages);
        root.addView(output);
        pick=button("Importer un modèle GGUF",v->{if(busy)return;Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,PICK);});
        download = button("Bibliothèque Hugging Face", v -> showCatalog());
        attachmentButton=MobileChrome.icon(this,"plus","Joindre un document, une image ou un audio",false,v->showAttachmentMenu());
        MobileChrome.circle(attachmentButton,MobileChrome.light?MobileChrome.SURFACE:MobileChrome.CONTAINER);
        speechAction = button("Modèle de transcription Vosk", v->{
            if(busy)return;
            File vocal=Attachments.speechModel(this);
            if(vocal.isDirectory()){
                new android.app.AlertDialog.Builder(this).setMessage("Supprimer le modèle vocal installé ?")
                .setPositiveButton("Supprimer",(a,b)->state.setText(Attachments.erase(vocal)?"Modèle vocal supprimé.":"Suppression incomplète.")).setNegativeButton("Annuler",null).show();
            }else{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");startActivityForResult(i,42);}
        });
        LinearLayout composer = column();
        composer.setPadding(dp(6),dp(2),dp(6),dp(6));
        GradientDrawable composerSurface=MobileChrome.round(this,29,MobileChrome.light?Color.WHITE:MobileChrome.SURFACE);
        if(MobileChrome.light||MobileChrome.BACKGROUND==Color.BLACK)
            composerSurface.setStroke(Math.max(1,dp(1)),MobileChrome.separatorColor());
        composer.setBackground(composerSurface);
        prompt = new EditText(this);
        prompt.setBackgroundColor(Color.TRANSPARENT);
        prompt.setTextColor(MobileChrome.TEXT);
        prompt.setHintTextColor(MobileChrome.MUTED);
        prompt.setMinLines(1);
        prompt.setMaxLines(6);
        prompt.setTextSize(17);
        prompt.setPadding(dp(14),dp(12),dp(14),dp(8));
        prompt.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        prompt.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        prompt.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6000)});
        prompt.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        prompt.setMinHeight(dp(48));
        composer.addView(prompt,new LinearLayout.LayoutParams(-1,-2));
        screen.addView(state,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout actions=new LinearLayout(this);
        actions.setGravity(android.view.Gravity.CENTER_VERTICAL);
        actions.addView(attachmentButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams modelParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        modelParams.setMargins(dp(6),0,dp(6),0);
        actions.addView(modelLabel, modelParams);
        run=MobileChrome.icon(this,"send","Générer localement",true,v->start(false));
        prompt.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence t,int a,int c,int f){}
            public void onTextChanged(CharSequence t,int a,int before,int count){
                updateSendButton();
            }
            public void afterTextChanged(android.text.Editable e){}
        });
        actions.addView(run, new LinearLayout.LayoutParams(dp(48), dp(48)));
        stop = MobileChrome.icon(this,"stop","Arrêter",true, v -> {pauseModel.set(false);cancelled.set(true);if(nativeReady)stopNative();state.setText("Arrêt demandé…");});
        actions.addView(stop,new LinearLayout.LayoutParams(dp(48),dp(48)));
        pauseTransfer=button("Pause",v->{
            pauseModel.set(true);
            pauseTransfer.setEnabled(false);
            state.setText("Mise en pause…");
        });
        pauseTransfer.setVisibility(View.GONE);
        composer.addView(pauseTransfer);
        composer.addView(actions);

        LinearLayout.LayoutParams composerParams = new LinearLayout.LayoutParams(-1,-2);
        composerParams.setMargins(dp(10),dp(4),dp(10),0);
        screen.addView(composer, composerParams);
        connection.setPadding(0,dp(5),0,dp(4));
        screen.addView(connection,new LinearLayout.LayoutParams(-1,-2));
        // Recompute on window changes, including folding, split-screen and IME.
        screen.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int inset=Math.max(dp(10),(r-l-dp(740))/2);
            if(composerParams.leftMargin!=inset){
                composerParams.setMargins(inset,dp(4),inset,0);
                composer.setLayoutParams(composerParams);
                root.setPadding(inset+dp(6),dp(8),inset+dp(6),dp(10));
            }
            int lines=b-t<dp(460)?2:b-t<dp(600)?4:6;
            if(prompt.getMaxLines()!=lines)prompt.setMaxLines(lines);
        });
        screen.setFocusableInTouchMode(true);
        screen.requestFocus();
        imagePreview=new ImageView(this);imagePreview.setAdjustViewBounds(true);root.addView(imagePreview);
        videoPreview=new VideoView(this);root.addView(videoPreview,new LinearLayout.LayoutParams(-1,dp(220)));
        playMedia=button("Lire la création",v->play());root.addView(playMedia);
        saveMedia=button("Exporter la création",v->export());root.addView(saveMedia);
        setContentView(activitySurface);
        // Configure system bars after the actual content view exists.
        MobileInsets.install(getWindow(),screen,0,dp(2),0,dp(2));
        preview(null);
        if(savedState!=null){
            String restored=savedState.getString("workshop","Texte");
            if(SwipeNavigation.index(restored)>=0)workshop=restored;
            for(String name:SwipeNavigation.WORKSHOPS){
                if(name.equals(workshop))continue;
                if(savedState.containsKey("workshop-thread-"+name))inactiveThreads.put(name,savedState.getString("workshop-thread-"+name));
                if(savedState.containsKey("workshop-draft-"+name))inactiveDrafts.put(name,savedState.getString("workshop-draft-"+name,""));
            }
        }
        restoreWorkshopModel();
        select(workshop);
        if (savedState != null) {
            thread = savedState.getString("thread");
            if (thread != null) {
                renderMessages();
                if (media()) {
                    File file = new File(creation(thread), "creation." + MediaWorkshop.extension(workshop));
                    if (file.isFile()) preview(file);
                }
            }
            prompt.setText(savedState.getString("draft", ""));
            prompt.setSelection(prompt.length());
            if (savedState.getBoolean("exporting")) exporting = currentMedia;
            String photo=savedState.getString("camera-capture","");
            if(CameraAttachmentProvider.validName(photo))cameraCapture=new File(CameraAttachmentProvider.directory(this),photo);
        }
        refresh();
        refreshNetwork();
        android.util.Log.d("ClaudeUI","native chat initialized");
        if(savedState!=null&&savedState.getBoolean("reopen-appearance"))ui.post(()->{if(!isDestroyed())showAppearanceSettings();});
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("workshop", workshop);
        state.putString("thread", thread);
        // Android transports activity state in a size-limited Binder transaction.
        state.putString("draft",prompt.length()==0?submittedDraft:
            prompt.getText().subSequence(0,Math.min(prompt.length(),6000)).toString());
        state.putBoolean("exporting", exporting != null);
        state.putBoolean("reopen-appearance",reopenAppearance);
        if(cameraCapture!=null)state.putString("camera-capture",cameraCapture.getName());
        for(String name:SwipeNavigation.WORKSHOPS){
            if(name.equals(workshop))continue;
            if(inactiveThreads.containsKey(name))state.putString("workshop-thread-"+name,inactiveThreads.get(name));
            if(inactiveDrafts.containsKey(name))state.putString("workshop-draft-"+name,inactiveDrafts.get(name));
        }
    }
    private Button speechAction;

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void showCatalog(){
        if(busy)return;
        LinearLayout list=column();
        android.app.Dialog dialog=page("Bibliothèque Hugging Face",false,list);
        Button search=button("Rechercher",v->{dialog.dismiss();searchCatalog();});
        MobileChrome.configure(search,MobileChrome.PRIMARY,MobileChrome.ON_PRIMARY,26);
        list.addView(search,new LinearLayout.LayoutParams(-1,dp(50)));
        section(list,"Android · GGUF pour "+workshop);
        for(ModelCatalog entry:ModelCatalog.MODELS){
            option(list,entry.name,entry.usage+" · "+(entry.bytes>>20)+" Mio",()->{dialog.dismiss();confirmModel(entry);});
        }
        TextView info=MobileChrome.caption(this,"Internet est nécessaire pour télécharger un modèle. Après installation, les calculs restent sur le téléphone.",13);
        info.setPadding(dp(6),dp(10),dp(6),dp(10));list.addView(info);
        dialog.show();
        dialog.getWindow().setLayout(-1,-1);
        dialog.getWindow().setStatusBarColor(MobileChrome.BACKGROUND);
        dialog.getWindow().setNavigationBarColor(MobileChrome.BACKGROUND);
    }

    private void confirmModel(ModelCatalog entry) {
        long saved=entry.partial(getFilesDir()).length();
        android.app.ActivityManager.MemoryInfo memory=new android.app.ActivityManager.MemoryInfo();
        android.app.ActivityManager manager=(android.app.ActivityManager)getSystemService(Context.ACTIVITY_SERVICE);
        if(manager!=null)manager.getMemoryInfo(memory);
        boolean limited=memory.availMem>0&&entry.bytes>memory.availMem-memory.threshold;
        android.app.AlertDialog.Builder choice=new android.app.AlertDialog.Builder(this).setTitle(entry.name)
                .setMessage("GGUF · " + (entry.bytes >> 20) + " Mio. " +
                    (saved>0?(saved>>20)+" Mio déjà reçus. Reprise si le serveur le permet.":"Le modèle sera enregistré sur cet appareil.")+
                    (limited?"\n\nRAM disponible limitée. Un fichier plus petit est conseillé.":""))
                .setPositiveButton(saved>0?"Reprendre":"Télécharger", (d, which) -> installModel(entry))
                .setNegativeButton("Annuler",null);
        if(saved>0)choice.setNeutralButton("Effacer la partie reçue",(d,i)->{
            if(!busy&&!entry.partial(getFilesDir()).delete())state.setText("Suppression impossible.");
        });
        choice.show();
    }

    private void searchCatalog() {
        EditText query = new EditText(this);
        query.setSingleLine();
        query.setHint("Nom d’un modèle ou d’un auteur");
        new android.app.AlertDialog.Builder(this).setTitle("Recherche Hugging Face").setView(query)
            .setNegativeButton("Annuler", null).setPositiveButton("Rechercher", (d, which) -> {
                String term = query.getText().toString().trim();
                if (!term.isEmpty()) loadCatalog(term, null);
            }).show();
    }

    private void loadCatalog(String term, String repository) {
        busy = true;
        cancelled.set(false);
        refresh();
        state.setText("Recherche sur Hugging Face…");
        worker.submit(() -> {
            try {
                if (repository == null) {
                    String[] repos = HubSearch.repositories(term);
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        boolean stopped = cancelled.get();
                        finishJob(stopped ? "Recherche annulée." : repos.length == 0 ? "Aucun dépôt GGUF trouvé." : "");
                        if (!stopped && repos.length > 0) new android.app.AlertDialog.Builder(this)
                            .setTitle("Dépôts GGUF").setItems(repos, (d, i) -> loadCatalog(term, repos[i]))
                            .setNegativeButton("Fermer", null).show();
                    });
                } else {
                    ModelCatalog[] models = HubSearch.files(repository);
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        boolean stopped = cancelled.get();
                        finishJob(stopped ? "Recherche annulée." : models.length == 0 ? "Aucun GGUF monofichier disponible." : "");
                        if (stopped || models.length == 0) return;
                        String[] labels = new String[models.length];
                        for (int i = 0; i < labels.length; i++) labels[i] = models[i].label();
                        new android.app.AlertDialog.Builder(this).setTitle(repository)
                            .setItems(labels, (d, i) -> confirmModel(models[i])).setNegativeButton("Fermer", null).show();
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> finishJob("Recherche · " + e.getMessage()));
            }
        });
    }

    private void installModel(ModelCatalog entry) {
        if (busy) return;
        refreshNetwork();
        if (!hasInternetRoute()) {
            state.setText("Connexion requise pour télécharger un modèle.");
            return;
        }
        busy = true;
        cancelled.set(false);
        refresh();
        pauseModel.set(false);
        pauseTransfer.setEnabled(true);
        pauseTransfer.setVisibility(View.VISIBLE);
        state.setText("Connexion à Hugging Face…");
        worker.submit(() -> {
            try {
                long[] lastProgress={-1000L};
                File file=entry.install(getFilesDir(),cancelled::get,pauseModel::get,percent->{
                    long now=android.os.SystemClock.elapsedRealtime();
                    if(percent<100&&now-lastProgress[0]<250)return;
                    lastProgress[0]=now;
                    ui.post(()->{
                        if(!isDestroyed()&&!cancelled.get())state.setText("Téléchargement · "+percent+" %");
                    });
                });
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    pauseTransfer.setVisibility(View.GONE);
                    useModel(file,entry.name);
                    finishJob("Modèle installé et sélectionné.");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if(isDestroyed())return;
                    pauseTransfer.setVisibility(View.GONE);
                    finishJob(pauseModel.get()?"En pause · sélectionnez à nouveau ce modèle pour reprendre.":cancelled.get()?"Téléchargement annulé.":"Téléchargement · "+e.getMessage());
                });
            }
        });
    }

    private void option(LinearLayout list,String title,String description,Runnable action){
        String glyph="database";
        if(title.contains("Hugging")||title.equals("Rechercher"))glyph="search";
        else if(title.contains("Importer"))glyph="import";
        else if(title.contains("Vosk"))glyph="mic";
        else if(title.contains("modèle")||title.contains("Modèles"))glyph="database";
        else if(title.contains("Tester"))glyph="test";
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin=dp(6);
        View row=MobileChrome.row(this,glyph,styleOf(list).tone,title,description,action);
        LinearLayout card=column();card.setBackground(MobileChrome.round(this,20,styleOf(list).card));card.setClipToOutline(true);
        card.addView(row,new LinearLayout.LayoutParams(-1,-2));
        list.addView(card,params);
    }

    /** Section colour and card fill, inherited by every row of a page. */
    private static final class PageStyle{
        final int tone,card;
        PageStyle(int tone,int card){this.tone=tone;this.card=card;}
    }
    private static PageStyle styleOf(View list){
        return list.getTag() instanceof PageStyle?(PageStyle)list.getTag():
            new PageStyle(MobileChrome.TONE_ASSISTANT,MobileChrome.SURFACE);
    }
    private static int pageTone(String title){
        switch(title){
            case "Modèles et stockage":case "Modèles installés":case "Modèle local":case "Modèles locaux":
            case "Bibliothèque Hugging Face":case "Performances":return MobileChrome.TONE_AI;
            case "Apparence":case "WebUI":case "Mises à jour":case "Confidentialité et données":return MobileChrome.TONE_APP;
            case "Changer d’atelier":return MobileChrome.TONE_WORKSHOP;
            default:return MobileChrome.TONE_ASSISTANT;
        }
    }

    private void section(LinearLayout list,String text){
        TextView heading=MobileChrome.caption(this,text,13);
        heading.setTextColor(MobileChrome.MUTED);
        heading.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
        heading.setPadding(dp(6),dp(18),0,dp(9));
        list.addView(heading);
    }

    private LinearLayout group(LinearLayout list,String title){
        return group(list,title,styleOf(list).tone);
    }

    private LinearLayout group(LinearLayout list,String title,int tone){
        section(list,title);
        PageStyle style=new PageStyle(tone,styleOf(list).card);
        LinearLayout group=column();group.setBackground(MobileChrome.round(this,18,style.card));
        group.setTag(style);
        group.setClipToOutline(true);
        list.addView(group,new LinearLayout.LayoutParams(-1,-2));
        return group;
    }

    private void row(LinearLayout group,String glyph,String title,String description,Runnable action){
        if(group.getChildCount()>0){
            View separator=new View(this);separator.setBackgroundColor(MobileChrome.separatorColor());
            LinearLayout.LayoutParams line=new LinearLayout.LayoutParams(-1,dp(1));line.setMarginStart(dp(64));line.setMarginEnd(dp(12));
            group.addView(separator,line);
        }
        View item=MobileChrome.row(this,glyph,styleOf(group).tone,title,description,action);
        item.setTag(title+" "+description);
        group.addView(item,new LinearLayout.LayoutParams(-1,-2));
    }

    private android.app.Dialog page(String title,boolean bottom,LinearLayout content){
        return page(title,bottom,content,null);
    }

    private android.app.Dialog page(String title,boolean bottom,LinearLayout content,Runnable back){
        int theme="light".equals(chosenTheme)?R.style.ClaudeLightTheme:"oled".equals(chosenTheme)?R.style.ClaudeOledTheme:R.style.ClaudeTheme;
        android.app.Dialog dialog=bottom?new android.app.Dialog(this):new android.app.Dialog(this,theme);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        content.setTag(new PageStyle(pageTone(title),bottom?MobileChrome.sheetCard():MobileChrome.SURFACE));
        LinearLayout shell=column();
        shell.setPadding(dp(16),dp(10),dp(16),dp(14));
        shell.setBackground(MobileChrome.round(this,bottom?28:0,bottom?MobileChrome.SURFACE:MobileChrome.BACKGROUND));
        if(bottom){
            View handle=new View(this);handle.setBackground(MobileChrome.round(this,3,MobileChrome.MUTED));
            LinearLayout.LayoutParams handleParams=new LinearLayout.LayoutParams(dp(32),dp(4));
            handleParams.gravity=android.view.Gravity.CENTER_HORIZONTAL;handleParams.bottomMargin=dp(8);
            shell.addView(handle,handleParams);
            TextView heading=label(title,22);heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            heading.setPadding(dp(6),dp(5),dp(6),dp(10));shell.addView(heading);
        }else{
            Runnable goBack=()->{
                dialog.dismiss();
                if(back!=null){returningPage=true;try{back.run();}finally{returningPage=false;}}
            };
            LinearLayout toolbar=new LinearLayout(this);toolbar.setGravity(android.view.Gravity.CENTER_VERTICAL);
            toolbar.setBackgroundColor(Color.TRANSPARENT);
            toolbar.setPadding(dp(4),0,dp(12),0);
            toolbar.addView(MobileChrome.icon(this,"back","Retour",false,v->goBack.run()),new LinearLayout.LayoutParams(dp(48),dp(48)));
            TextView heading=label(title,19);
            heading.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
            heading.setPadding(dp(4),dp(6),0,dp(6));heading.setMaxLines(2);
            toolbar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
            shell.addView(toolbar,new LinearLayout.LayoutParams(-1,dp(58)));
            if(back!=null)dialog.setOnKeyListener((d,key,event)->{
                if(key==android.view.KeyEvent.KEYCODE_BACK&&event.getAction()==android.view.KeyEvent.ACTION_UP){goBack.run();return true;}
                return false;
            });
        }
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(false);scroll.setVerticalScrollBarEnabled(false);
        content.setPadding(0,dp(6),0,dp(12));
        if(!bottom)scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int edge=Math.max(0,(r-l-dp(700))/2);
            if(content.getPaddingLeft()!=edge)content.setPadding(edge,dp(6),edge,dp(12));
        });
        scroll.addView(content);shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        dialog.setContentView(shell);
        android.view.Window w=dialog.getWindow();
        w.setBackgroundDrawableResource(android.R.color.transparent);
        w.setGravity(bottom?android.view.Gravity.BOTTOM:android.view.Gravity.FILL);
        w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if(!bottom){
            w.setWindowAnimations(returningPage?R.style.ClaudeReturnMotion:R.style.ClaudePageMotion);
            MobileInsets.install(w,shell,dp(8),dp(4),dp(8),dp(6));
        }
        return dialog;
    }

    private void showFullPage(android.app.Dialog dialog){
        dialog.show();dialog.getWindow().setLayout(-1,-1);
    }

    private View attachmentTile(String glyph,String title,boolean enabled,Runnable action){
        LinearLayout tile=column();tile.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(6),dp(14),dp(6),dp(12));tile.setMinimumHeight(dp(96));
        tile.setBackground(MobileChrome.ripple(this,MobileChrome.sheetCard(),18));
        tile.addView(MobileChrome.settingIcon(this,glyph,MobileChrome.TONE_ASSISTANT),new LinearLayout.LayoutParams(dp(40),dp(40)));
        TextView name=label(title,13);name.setGravity(android.view.Gravity.CENTER);
        name.setPadding(0,dp(8),0,0);name.setMaxLines(2);tile.addView(name);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.setContentDescription(title);tile.setFocusable(true);tile.setEnabled(enabled);
        tile.setAlpha(enabled?1f:.55f);tile.setClickable(enabled);
        if(enabled)tile.setOnClickListener(v->action.run());
        return tile;
    }
    private void showAttachmentMenu(){
        if(busy||loadingConversation)return;
        android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE);
        if(ime!=null)ime.hideSoftInputFromWindow(prompt.getWindowToken(),0);
        prompt.clearFocus();
        LinearLayout list=column();android.app.Dialog dialog=page("Ajouter à la discussion",true,list);
        LinearLayout tiles=new LinearLayout(this);
        String[] glyphs={"camera","photo","file"},labels={"Caméra","Photos","Fichiers"};
        Runnable[] actions={this::capturePhoto,()->chooseAttachment("image/*",null,true),
            ()->chooseAttachment("*/*",new String[]{"text/*","application/json","application/xml"},false)};
        boolean cameraAvailable=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).resolveActivity(getPackageManager())!=null;
        for(int i=0;i<labels.length;i++){
            final Runnable action=actions[i];
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,1);
            // Same height even when a large font wraps only one label, and
            // outer edges flush with the cards below.
            lp.setMarginStart(i==0?0:dp(8));
            tiles.addView(attachmentTile(glyphs[i],labels[i],i!=0||cameraAvailable,()->{dialog.dismiss();action.run();}),lp);
        }
        list.addView(tiles,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout inputs=group(list,"Sources locales");
        row(inputs,"mic","Audio et vidéo","Transcrire une piste avec Vosk sur cet appareil",()->{
            dialog.dismiss();
            if(!Attachments.speechModel(this).isDirectory()){
                new android.app.AlertDialog.Builder(this).setTitle("Modèle de transcription requis")
                    .setMessage("Installez un modèle vocal Vosk pour transcrire les fichiers audio et vidéo sans Internet.")
                    .setPositiveButton("Importer le modèle",(a,b)->speechAction.performClick()).setNegativeButton("Annuler",null).show();return;
            }
            chooseAttachment("*/*",new String[]{"audio/*","video/*"},false);
        });
        row(inputs,"paste","Coller du texte","Ajouter le contenu du presse-papiers",()->{dialog.dismiss();pasteAttachment();});
        personalNote(list,"Photos : extraction locale du texte. Fichiers : texte, JSON et XML. L’audio nécessite un modèle vocal installé.");
        workshopRows(list,dialog);
        LinearLayout models=group(list,"Modèles",MobileChrome.TONE_AI);
        row(models,"search","Bibliothèque Hugging Face","Découvrir un modèle local",()->{dialog.dismiss();showCatalog();});
        dialog.show();
        dialog.getWindow().setLayout(-1,Math.min(dp(690),getResources().getDisplayMetrics().heightPixels-dp(60)));
    }
    private void showWorkshops(){
        if(busy||loadingConversation)return;
        LinearLayout list=column();
        android.app.Dialog dialog=page("Changer d’atelier",true,list);
        workshopRows(list,dialog);
        dialog.show();
        dialog.getWindow().setLayout(-1,Math.min(dp(520),getResources().getDisplayMetrics().heightPixels-dp(60)));
    }

    private void workshopRows(LinearLayout list,android.app.Dialog dialog){
        String[] descriptions={"Écrire et résumer","Programmer et déboguer","Illustrer une idée","Animer une scène","Composer une mélodie"};
        LinearLayout modes=group(list,"Ateliers",MobileChrome.TONE_WORKSHOP);
        String[] icons={"chat","code-brackets","photo","video","music"};
        for(int i=0;i<SwipeNavigation.WORKSHOPS.length;i++){
            String name=SwipeNavigation.WORKSHOPS[i];
            row(modes,icons[i],name,name.equals(workshop)?"Atelier actuel":descriptions[i],()->{dialog.dismiss();select(name);});
        }
    }

    private void chooseAttachment(String type,String[] types,boolean photos){
        if(busy||loadingConversation)return;
        if(photos&&android.os.Build.VERSION.SDK_INT>=33){
            try{
                Intent photo=new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);photo.setType("image/*");
                startActivityForResult(photo,41);return;
            }catch(android.content.ActivityNotFoundException ignored){}
        }
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType(type);intent.addCategory(Intent.CATEGORY_OPENABLE);
        if(types!=null)intent.putExtra(Intent.EXTRA_MIME_TYPES,types);
        try{startActivityForResult(intent,41);}
        catch(android.content.ActivityNotFoundException e){Toast.makeText(this,"Sélecteur de fichiers indisponible.",Toast.LENGTH_SHORT).show();}
    }
    private void pasteAttachment(){
        android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
        android.content.ClipData clip=clipboard==null?null:clipboard.getPrimaryClip();
        CharSequence value=clip==null||clip.getItemCount()==0?null:clip.getItemAt(0).getText();
        if(value==null||value.length()==0){state.setText("Aucun texte dans le presse-papiers.");return;}
        if(value.length()+prompt.length()+1>6000){state.setText("Le texte dépasse la limite de 6 000 caractères.");return;}
        if(prompt.length()>0)prompt.append("\n");
        prompt.append(value);prompt.setSelection(prompt.length());state.setText("Texte ajouté.");
    }
    private void capturePhoto(){
        if(busy||loadingConversation)return;
        try{
            File dir=CameraAttachmentProvider.directory(this);
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cache photo inaccessible");
            File[] old=dir.listFiles();
            if(old!=null)for(File f:old)if(CameraAttachmentProvider.validName(f.getName())&&System.currentTimeMillis()-f.lastModified()>86400000L)f.delete();
            File photo=new File(dir,"capture-"+java.util.UUID.randomUUID()+".jpg");
            if(!photo.createNewFile())throw new IOException("Fichier photo inaccessible");
            cameraCapture=photo;
            Uri uri=CameraAttachmentProvider.uri(this,photo);
            Intent intent=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT,uri);
            intent.setClipData(android.content.ClipData.newRawUri("Photo Claude",uri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(intent,CAPTURE_PHOTO);
        }catch(Exception e){
            if(cameraCapture!=null){removeCameraPhoto(cameraCapture);cameraCapture=null;}
            state.setText("Appareil photo indisponible · "+e.getMessage());
        }
    }
    private void removeCameraPhoto(File file){
        try{revokeUriPermission(CameraAttachmentProvider.uri(this,file),Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);}catch(Exception ignored){}
        file.delete();
    }
    private void importAttachment(Uri uri,File temporary){
        if(busy||loadingConversation){if(temporary!=null)removeCameraPhoto(temporary);return;}
        busy=true;cancelled.set(false);refresh();state.setText("Lecture locale en cours…");
        worker.submit(()->{
            try{
                String mime=getContentResolver().getType(uri);String content;
                if(temporary!=null||mime!=null&&mime.startsWith("image/"))content=Attachments.image(this,uri);
                else if(mime!=null&&(mime.startsWith("audio/")||mime.startsWith("video/")))content=Attachments.audio(this,uri,cancelled::get);
                else{
                    try(InputStream in=getContentResolver().openInputStream(uri)){
                        if(in==null)throw new IOException("Document inaccessible");
                        ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buf=new byte[2048];int n;
                        while((n=in.read(buf))!=-1){if(cancelled.get())throw new IOException("Import annulé");if(bytes.size()+n>24000)throw new IOException("Document trop long");bytes.write(buf,0,n);}
                        content=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
                    }
                }
                String added=content.trim();
                if(added.isEmpty())throw new IOException("Aucun texte extrait.");
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    if(!cancelled.get()&&added.length()+prompt.length()+1<=6000){
                        if(prompt.length()>0)prompt.append("\n");prompt.append(added);prompt.setSelection(prompt.length());finishJob("Pièce jointe intégrée.");
                    }else finishJob("Import annulé ou contexte mobile dépassé (6 000 caractères).");
                });
            }catch(Exception e){runOnUiThread(()->finishJob("Pièce jointe · "+e.getMessage()));}
            finally{if(temporary!=null)removeCameraPhoto(temporary);}
        });
    }

    private void showModelMenu(){
        if(busy)return;
        LinearLayout list=column();
        android.app.Dialog dialog=page("Modèles locaux",true,list);
        File[] files=installedModels();
        TextView selected=MobileChrome.caption(this,"Android · "+workshop+" · GGUF sur cet appareil",13);
        selected.setPadding(dp(6),0,dp(6),dp(10));
        list.addView(selected);
        if(files.length>0){
            LinearLayout choices=column();
            list.addView(choices);
            for(File file:files){
                boolean current=file.equals(model);
                String detail=(current?"Sélectionné · ":"")+(file.length()>>20)+" Mio";
                row(choices,current?"check":"database",display(file),detail,()->{
                    dialog.dismiss();chooseInstalled(file);
                });
            }
            if(files.length>4)searchable(list,"Rechercher un modèle",choices);
        }
        option(list,"Importer un modèle GGUF","",()->{dialog.dismiss();pick.performClick();});
        option(list,"Bibliothèque Hugging Face","",()->{dialog.dismiss();download.performClick();});
        option(list,"Tester hors ligne","",()->{dialog.dismiss();if(model==null)state.setText("Importez un modèle GGUF pour le test.");else start(true);});
        option(list,"Gérer les modèles","",()->{dialog.dismiss();models();});
        option(list,"Modèle de transcription Vosk","",()->{dialog.dismiss();speechAction.performClick();});
        dialog.show();
        dialog.getWindow().setLayout(-1,Math.min(dp(550),getResources().getDisplayMetrics().heightPixels-dp(56)));
    }

    private void showSettingsPage(){
        if(busy)return;
        LinearLayout list=column();
        android.app.Dialog dialog=page("Paramètres",false,list);
        LinearLayout identity=new LinearLayout(this);identity.setGravity(android.view.Gravity.CENTER_VERTICAL);
        identity.setPadding(dp(16),dp(15),dp(16),dp(15));
        identity.setBackgroundColor(Color.TRANSPARENT);
        ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.studio_icon);logo.setContentDescription("Logo Claude");
        LinearLayout.LayoutParams icon=new LinearLayout.LayoutParams(dp(48),dp(48));icon.setMarginEnd(dp(14));
        identity.addView(logo,icon);
        LinearLayout names=column();TextView name=label("Claude",21);name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);name.setPadding(0,0,0,dp(3));
        names.addView(name);names.addView(MobileChrome.caption(this,"Version "+installedVersion+" · IA locale",13));
        identity.addView(names,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams card=new LinearLayout.LayoutParams(-1,-2);card.topMargin=dp(10);
        list.addView(identity,card);
        LinearLayout engines=group(list,"Intelligence artificielle",MobileChrome.TONE_AI);
        row(engines,"storage","Modèles et stockage","Modèles locaux et bibliothèque",()->{dialog.dismiss();showModelSettings();});
        row(engines,"gauge","Performances","Moteur, mémoire et test local",()->{dialog.dismiss();showPerformanceSettings();});
        LinearLayout assistant=group(list,"Personnalisation de l’IA");
        row(assistant,"memory","Mémoire de l’IA","Informations enregistrées entre les discussions",()->{dialog.dismiss();showPersonalization("memory");});
        row(assistant,"skills","Compétences","Instructions réutilisables",()->{dialog.dismiss();showPersonalization("skills");});
        row(assistant,"plugin","Plugins","Outils locaux et commandes",()->{dialog.dismiss();showPersonalization("plugins");});
        LinearLayout application=group(list,"Application",MobileChrome.TONE_APP);
        row(application,"palette","Apparence","Clair, sombre et sombre OLED",()->{dialog.dismiss();showAppearanceSettings();});
        row(application,"browser","WebUI","Interface depuis le navigateur",()->{dialog.dismiss();showWebUiSettings();});
        row(application,"update","Mises à jour","Version et vérification automatique",()->{dialog.dismiss();showUpdates();});
        row(application,"shield","Confidentialité et données","Stockage et fonctionnement hors ligne",()->{dialog.dismiss();showPrivacySettings();});
        searchable(list,"Rechercher un réglage",engines,assistant,application);
        showFullPage(dialog);
    }

    private void showWebUiSettings(){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page("WebUI",false,list,this::showSettingsPage);
        LinearLayout local=group(list,"Serveur local");
        if(webServer==null){
            personalNote(local,"Arrêté · aucun port ouvert");
            row(local,"play","Démarrer WebUI","Utiliser le modèle installé depuis le navigateur du téléphone",()->{
                dialog.dismiss();startWebServer();
            });
        }else{
            personalNote(local,"Actif · uniquement sur 127.0.0.1:1420");
            row(local,"external","Ouvrir WebUI","Ouvrir la session sécurisée",()->{
                if(webServer==null)return;
                try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(webServer.link())));}
                catch(Exception e){new android.app.AlertDialog.Builder(this).setMessage("Aucun navigateur disponible. Copiez le lien.").setPositiveButton("Fermer",null).show();}
            });
            row(local,"copy","Copier le lien sécurisé","Le lien contient un jeton de session privé",()->{
                if(webServer==null)return;
                android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
                if(clipboard!=null){
                    android.content.ClipData clip=android.content.ClipData.newPlainText("Session WebUI privée",webServer.link());
                    if(android.os.Build.VERSION.SDK_INT>=24){
                        android.os.PersistableBundle extras=new android.os.PersistableBundle();
                        extras.putBoolean("android.content.extra.IS_SENSITIVE",true);
                        clip.getDescription().setExtras(extras);
                    }
                    clipboard.setPrimaryClip(clip);
                }
                Toast.makeText(this,"Lien copié",Toast.LENGTH_SHORT).show();
            });
            row(local,"link","Afficher le lien sécurisé","Uniquement pour ce navigateur",()->{
                if(webServer!=null)new android.app.AlertDialog.Builder(this).setTitle("Lien de session privé").setMessage(webServer.link()).setPositiveButton("Fermer",null).show();
            });
            row(local,"stop","Arrêter WebUI","Fermer le serveur et révoquer le jeton",()->{
                closeWebServer();dialog.dismiss();showWebUiSettings();
            });
        }
        personalNote(list,"Les cinq ateliers utilisent le moteur du téléphone. Le navigateur n’accède ni aux autres applications ni aux fichiers privés. WebUI reste disponible tant que Claude reste en mémoire ; pas d’accès réseau local ni Internet entrant.");
        showFullPage(dialog);
    }

    private <T> T webOnMain(long session,Callable<T> action)throws Exception{
        FutureTask<T> call=new FutureTask<>(()->{
            if(isDestroyed()||webServer==null||session!=webSession)throw new IOException("Session fermée");
            return action.call();
        });
        if(!ui.post(call))throw new IOException("Application indisponible");
        try{return call.get(5,TimeUnit.SECONDS);}
        catch(Exception e){call.cancel(false);Throwable cause=e.getCause();if(cause instanceof Exception)throw (Exception)cause;throw new IOException("Application occupée");}
    }
    private void startWebServer(){
        if(busy||webServer!=null)return;
        long session=++webSession;
        busy=true;cancelled.set(false);refresh();stop.setEnabled(false);state.setText("Démarrage de WebUI…");
        worker.execute(()->{
            try{
                LocalWebServer opened=new LocalWebServer(this,new LocalWebServer.Bridge(){
                    public org.json.JSONObject handle(String path,org.json.JSONObject body)throws Exception{
                        return webOnMain(session,()->webRequest(path,body));
                    }
                    public File output()throws Exception{return webOnMain(session,()->webOutput);}
                });
                pendingWebServer=opened;
                if(session!=webSession||isDestroyed()){opened.close();pendingWebServer=null;return;}
                ui.post(()->{
                    pendingWebServer=null;
                    if(isDestroyed()||session!=webSession){opened.close();return;}
                    webServer=opened;finishJob("WebUI actif · accès sur cet appareil.");showWebUiSettings();
                });
            }catch(Exception e){ui.post(()->finishJob("WebUI · port local indisponible : "+e.getMessage()));}
        });
    }
    private void closeWebServer(){
        ++webSession;
        LocalWebServer pending=pendingWebServer;pendingWebServer=null;if(pending!=null)pending.close();
        if(webServer!=null){webServer.close();webServer=null;}
        webStream=null;webThreads.clear();webId="";webState="";webKind="";webPrompt="";webAnswer="";webMessage="";webOutput=null;
    }
    private org.json.JSONObject webStatus()throws org.json.JSONException{
        // Drain JNI chunks only when a browser requests a snapshot. All tabs
        // receive the same UTF-8 text, including after a background pause.
        if(webStream!=null){
            String delta=webStream.take();
            if(delta!=null)webAnswer+=delta;
        }
        org.json.JSONObject choices=new org.json.JSONObject();
        for(String kind:SwipeNavigation.WORKSHOPS){
            String name=modelName(kind);
            choices.put(kind,name.isEmpty()?"":getPreferences(0).getString("name-"+name,name));
        }
        return new org.json.JSONObject().put("model",model==null?"":display(model)).put("workshopModels",choices).put("busy",busy||loadingConversation)
            .put("webBusy",webBusy).put("id",webId).put("kind",webKind).put("state",webState)
            .put("prompt",webPrompt).put("answer",webAnswer).put("message",webBusy?webMessage:busy?"Une opération locale est en cours":webMessage)
            .put("media",webOutput==null?"":MediaWorkshop.extension(webKind));
    }
    private static boolean webKindAllowed(String kind){
        return "Texte".equals(kind)||"Code".equals(kind)||"Image".equals(kind)||"Vidéo".equals(kind)||"Musique".equals(kind);
    }
    private org.json.JSONObject webRequest(String path,org.json.JSONObject body)throws Exception{
        if(path.equals("/api/status"))return webStatus();
        if(path.equals("/api/stop")){
            if(!webBusy)throw new IOException("Aucune création WebUI en cours");
            cancelled.set(true);if(nativeReady)stopNative();webMessage="Arrêt demandé…";return webStatus();
        }
        if(busy||loadingConversation)throw new IOException("Une opération est déjà en cours");
        String kind=body.getString("kind");
        if(!webKindAllowed(kind))throw new IOException("Atelier inconnu");
        if(path.equals("/api/new")){
            webThreads.remove(kind);
            if(kind.equals(webKind)){webId="";webState="";webPrompt="";webAnswer="";webOutput=null;webMessage="Nouvelle discussion";}
            return webStatus();
        }
        if(!path.equals("/api/generate"))throw new IOException("Action inconnue");
        String q=body.getString("prompt").trim();
        if(q.isEmpty()||q.length()>6000)throw new IOException("Demande de 1 à 6000 caractères requise");
        boolean creating=!("Texte".equals(kind)||"Code".equals(kind));
        boolean command=!creating&&personal.handles(q);
        File selected=workshopModel(kind);
        if(!command&&(!nativeReady||selected==null))throw new IOException("Installez et sélectionnez un modèle GGUF dans Claude");
        // Optional response length for real text/code inference. Media grammars
        // still need their full budget; old WebUI clients keep the same default.
        int maxTokens=creating?1024:384;
        if(body.has("max_tokens")){
            Object value=body.opt("max_tokens");
            if(creating||!(value instanceof Integer)||((Integer)value)<16||((Integer)value)>384)
                throw new IOException("Limite de réponse Texte/Code : 16 à 384 tokens");
            maxTokens=(Integer)value;
        }
        startWebGeneration(kind,q,creating,command,maxTokens,selected);
        return webStatus();
    }
    private void startWebGeneration(String kind,String q,boolean creating,boolean command,int maxTokens,File selected){
        final String previous=creating?null:webThreads.get(kind),next=previous==null?java.util.UUID.randomUUID().toString():previous;
        final InferencePolicy policy=inferencePolicy();
        final boolean retain=!command&&canCache(selected,creating,policy);
        final String key=command?"":selected.getAbsolutePath()+":"+selected.length()+":"+selected.lastModified();
        webId=java.util.UUID.randomUUID().toString();webKind=kind;webPrompt=q;webState="running";webAnswer="";webOutput=null;
        webMessage=command?"Exécution de l’outil local…":"Calcul local sur le téléphone…";
        ui.removeCallbacks(expireCache);
        final ResponseBuffer stream=command||creating?null:new ResponseBuffer();
        webStream=stream;
        webBusy=true;busy=true;cancelled.set(false);if(nativeReady)resetStop();refresh();state.setText("WebUI · "+webMessage);
        worker.execute(()->{
            try{
                String answer;
                File resultFile=null;
                if(command){
                    answer=personal.command(q);if(answer==null)throw new IOException("Commande inconnue");
                }else{
                    String context=creating?"":personal.context();
                    String recent=previous==null?"":conversations.recent(previous,context.isEmpty()?2200:1200);
                    String request=creating?MediaWorkshop.instructions(kind)+q:recent+context+("Code".equals(kind)?"Réponds avec du code et des explications utiles :\n":"")+q;
                    byte[] result=generateNative(selected.getAbsolutePath(),request.getBytes(StandardCharsets.UTF_8),maxTokens,policy.threads,policy.batch,policy.poll,policy.snapshotMs,creating?MediaWorkshop.grammar(kind):null,key,retain,stream);
                    if(result==null)throw new IOException("Réponse locale indisponible");
                    answer=new String(result,StandardCharsets.UTF_8);
                    if(creating)resultFile=MediaWorkshop.render(creation(next),kind,answer,cancelled::get);
                }
                if(cancelled.get()){
                    if(resultFile!=null)Attachments.erase(creation(next));
                    throw new IOException("Génération annulée");
                }
                try{conversations.add(kind,next,q,resultFile==null?answer:resultFile.getName());}
                catch(Exception e){if(resultFile!=null)Attachments.erase(creation(next));throw e;}
                final File file=resultFile;final String text=resultFile==null?answer:"Création enregistrée · "+resultFile.getName();
                ui.post(()->{
                    if(isDestroyed())return;
                    webStream=null;webThreads.put(kind,next);webOutput=file;webAnswer=text;webState="done";webMessage="Terminé · enregistré dans l’historique";
                    webBusy=false;finishJob("WebUI · terminé.");scheduleCacheRelease(retain);
                });
            }catch(Exception e){
                if(nativeReady)releaseNativeCache();
                ui.post(()->{
                    if(isDestroyed())return;
                    webStream=null;webAnswer="";webBusy=false;webState="error";webMessage=cancelled.get()?"Génération annulée":"Calcul · "+e.getMessage();
                    finishJob("WebUI · "+webMessage);
                });
            }
        });
    }

    private void showAppearanceSettings(){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page("Apparence",false,list,this::showSettingsPage);
        LinearLayout themes=group(list,"Thème");
        for(String[] item:new String[][]{{"light","Clair","Surfaces claires"},{"dark","Sombre","Graphite et lavande"},{"oled","Sombre OLED","Fond noir véritable"}}){
            String theme=item[0];
            row(themes,"light".equals(theme)?"sun":"oled".equals(theme)?"oled":"moon",item[1],item[2]+(theme.equals(chosenTheme)?" · Actif":""),()->{
                if(theme.equals(chosenTheme))return;
                if(loadingConversation){Toast.makeText(this,"Attendez le chargement de la discussion.",Toast.LENGTH_SHORT).show();return;}
                if(webServer!=null){state.setText("Arrêtez WebUI avant de changer de thème.");new android.app.AlertDialog.Builder(this).setMessage("Arrêtez WebUI avant de changer de thème.").setPositiveButton("Fermer",null).show();return;}
                getPreferences(0).edit().putString("theme",theme).apply();
                reopenAppearance=true;dialog.dismiss();recreate();
            });
        }
        LinearLayout reading=group(list,"Lecture");
        String[] labels={"Compacte","Normale","Grande"};
        int[] sizes={15,17,20};
        row(reading,"text","Taille des messages",labels[chatSize()==15?0:chatSize()==20?2:1],()->{
            new android.app.AlertDialog.Builder(this).setTitle("Taille des messages")
                .setItems(labels,(d,i)->{
                    if(busy||loadingConversation)return;
                    getPreferences(0).edit().putInt("chat-size",sizes[i]).apply();
                    dialog.dismiss();
                    if(thread!=null&&!media())renderMessages();
                    showAppearanceSettings();
                }).show();
        });
        showFullPage(dialog);
    }

    private String personalTitle(String kind){
        return "memory".equals(kind)?"Mémoire de l’IA":"skills".equals(kind)?"Compétences":"Plugins";
    }
    private Switch personalSwitch(LinearLayout list,String glyph,String text,boolean checked,java.util.function.Consumer<Boolean> action){
        LinearLayout line=new LinearLayout(this);line.setGravity(android.view.Gravity.CENTER_VERTICAL);line.setPadding(dp(12),dp(6),dp(12),dp(6));
        LinearLayout.LayoutParams icon=new LinearLayout.LayoutParams(dp(34),dp(34));icon.setMarginEnd(dp(12));
        line.addView(MobileChrome.settingIcon(this,glyph,styleOf(list).tone),icon);
        Switch sw=new Switch(this);sw.setText(text);sw.setTextSize(15);sw.setTextColor(MobileChrome.TEXT);
        sw.setMinHeight(dp(48));sw.setPadding(0,dp(8),0,dp(8));sw.setChecked(checked);
        sw.setOnCheckedChangeListener((b,v)->action.accept(v));
        line.addView(sw,new LinearLayout.LayoutParams(0,-2,1));list.addView(line,new LinearLayout.LayoutParams(-1,-2));
        return sw;
    }
    private void personalNote(LinearLayout list,String text){
        TextView note=MobileChrome.caption(this,text,13);note.setPadding(dp(10),dp(10),dp(10),dp(8));list.addView(note);
    }
    private void showPersonalization(String kind){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page(personalTitle(kind),false,list,this::showSettingsPage);
        LinearLayout preferences=group(list,"Activation");
        personalSwitch(preferences,"memory".equals(kind)?"memory":"skills".equals(kind)?"skills":"plugin","memory".equals(kind)?"Utiliser la mémoire":"skills".equals(kind)?"Utiliser les compétences":"Activer les plugins",personal.enabled(kind),v->personal.enabled(kind,v));
        if("plugins".equals(kind)){
            LinearLayout builtin=group(list,"Outils intégrés");
            for(String[] tool:new String[][]{{"calcul","Calculatrice · /calcul 2+3*4"},{"date","Date locale · /date"},{"texte","Statistiques · /texte un texte"}})
                personalSwitch(builtin,"calcul".equals(tool[0])?"calculator":"date".equals(tool[0])?"calendar":"text",tool[1],personal.builtInEnabled(tool[0]),v->personal.builtInEnabled(tool[0],v));
            personalNote(list,"Les outils s’exécutent uniquement avec une commande explicite. Les plugins importés utilisent des transformations de texte autorisées, sans code exécutable ni accès réseau.");
        }else if("memory".equals(kind)){
            personalNote(list,"Ajoutez une information ici ou écrivez « Souviens-toi que… » ou /memoriser dans Texte ou Code. La mémoire est distincte de l’historique ; elle est injectée dans les prochaines demandes locales, dans la limite du contexte.");
        }else personalNote(list,"Les compétences sont des instructions Markdown appliquées aux demandes Texte et Code. Activez uniquement les instructions souhaitées.");
        LinearLayout saved=group(list,"plugins".equals(kind)?"Plugins personnalisés":"memory".equals(kind)?"Informations enregistrées":"Compétences enregistrées");
        try{
            java.util.List<AssistantContext.Entry> entries=personal.list(kind);
            if(entries.isEmpty())personalNote(saved,"Aucun élément enregistré.");
            for(AssistantContext.Entry e:entries){
                row(saved,"memory".equals(kind)?"memory":"skills".equals(kind)?"file":"plugin","plugins".equals(kind)?"/"+e.name:e.name,e.enabled?"Activé · "+e.content:"Désactivé",()->{dialog.dismiss();editPersonal(kind,e);});
            }
        }catch(Exception e){personalNote(list,e.getMessage());}
        LinearLayout actions=group(list,"Gestion");
        row(actions,"plus","memory".equals(kind)?"Ajouter une mémoire":"skills".equals(kind)?"Créer une compétence":"Créer un plugin","Enregistrer sur cet appareil",()->{dialog.dismiss();editPersonal(kind,null);});
        if(!"memory".equals(kind))row(actions,"import","skills".equals(kind)?"Importer un fichier Markdown":"Importer un plugin JSON","skills".equals(kind)?".md ou .txt":".json déclaratif",()->{
            dialog.dismiss();Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(i,"skills".equals(kind)?IMPORT_SKILL:IMPORT_PLUGIN);
        });
        row(actions,"trash","Tout supprimer","Supprimer uniquement cette catégorie",()->new android.app.AlertDialog.Builder(this).setTitle("Tout supprimer ?")
            .setMessage("Les éléments enregistrés de cette catégorie seront supprimés. Les discussions existantes restent intactes.")
            .setNegativeButton("Annuler",null).setPositiveButton("Supprimer",(a,b)->{
                personal.clear(kind);dialog.dismiss();showPersonalization(kind);
            }).show());
        showFullPage(dialog);
    }
    private EditText personalField(String hint,String value,int max,boolean multiline){
        EditText input=new EditText(this);input.setTextSize(15);input.setTextColor(MobileChrome.TEXT);input.setHintTextColor(MobileChrome.MUTED);
        input.setBackground(MobileChrome.round(this,16,MobileChrome.SURFACE));input.setPadding(dp(12),dp(10),dp(12),dp(10));
        input.setHint(hint);input.setText(value);input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        if(multiline){input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);input.setMinLines(4);input.setMaxLines(8);input.setGravity(android.view.Gravity.TOP);}
        else input.setSingleLine(true);
        return input;
    }
    private void editPersonal(String kind,AssistantContext.Entry existing){
        if(busy)return;
        boolean plugin="plugins".equals(kind);
        LinearLayout list=column();android.app.Dialog dialog=page(existing==null?"Nouvel élément":"Modifier",false,list,()->showPersonalization(kind));
        LinearLayout form=group(list,plugin?"Commande locale":"Contenu");
        EditText name=personalField(plugin?"Commande (ex. majuscules)":"Titre",existing==null?"":existing.name,80,false);
        form.addView(name,new LinearLayout.LayoutParams(-1,-2));
        EditText content=personalField(plugin?"upper, lower, trim, count, reverse":"Information ou instructions",existing==null?"":existing.content,3000,!plugin);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(8);form.addView(content,params);
        Switch enabled=personalSwitch(form,"check","Activé",existing==null||existing.enabled,v->{});
        LinearLayout actions=group(list,"Enregistrement");
        row(actions,"check","Enregistrer","Appliquer aux prochaines demandes",()->{
            try{
                personal.put(kind,AssistantContext.entry(existing==null?null:existing.id,name.getText().toString(),content.getText().toString(),enabled.isChecked()));
                dialog.dismiss();showPersonalization(kind);
            }catch(Exception e){new android.app.AlertDialog.Builder(this).setMessage(e.getMessage()).setPositiveButton("Fermer",null).show();}
        });
        if(existing!=null)row(actions,"trash","Supprimer définitivement","Retirer cet élément de la mémoire ou des outils",()->new android.app.AlertDialog.Builder(this)
            .setTitle("Supprimer cet élément ?").setNegativeButton("Annuler",null).setPositiveButton("Supprimer",(a,b)->{
                personal.remove(kind,existing.id);dialog.dismiss();showPersonalization(kind);
            }).show());
        showFullPage(dialog);
    }
    private void importPersonal(Uri uri,String kind){
        if(busy)return;
        busy=true;cancelled.set(false);refresh();state.setText("Import local…");
        worker.execute(()->{
            try{
                String name="Compétence importée",content;
                try(InputStream in=getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){
                    if(in==null)throw new IOException("Fichier inaccessible");
                    byte[] buf=new byte[4096];for(int n;(n=in.read(buf))!=-1;){
                        if(cancelled.get())throw new IOException("Import annulé");
                        if(out.size()+n>16384)throw new IOException("Fichier limité à 16 Kio");
                        out.write(buf,0,n);
                    }
                    content=new String(out.toByteArray(),StandardCharsets.UTF_8);
                }
                if("plugins".equals(kind)){
                    org.json.JSONObject json=new org.json.JSONObject(content);
                    if(json.length()!=2||!json.has("command")||!json.has("operation"))throw new IOException("JSON attendu : command et operation.");
                    name=json.getString("command");content=json.getString("operation");
                }else{
                    String first=content.trim().split("\\r?\\n",2)[0].replaceFirst("^#+\\s*","").trim();
                    if(!first.isEmpty())name=first.substring(0,Math.min(first.length(),80));
                }
                // Imported entries are disabled until reviewed by the user.
                personal.put(kind,AssistantContext.entry(null,name,content,false));
                ui.post(()->{if(!isDestroyed()){finishJob("Import terminé · élément désactivé jusqu’à validation.");showPersonalization(kind);}});
            }catch(Exception e){ui.post(()->finishJob("Import · "+e.getMessage()));}
        });
    }

    private void showModelSettings(){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page("Modèles et stockage",false,list,this::showSettingsPage);
        LinearLayout models=group(list,"Modèles locaux");
        row(models,"database","Modèles installés",model==null?"Aucun modèle sélectionné":display(model),()->{dialog.dismiss();models();});
        row(models,"search","Bibliothèque Hugging Face","Découvrir et télécharger",()->{dialog.dismiss();showCatalog();});
        row(models,"import","Importer un modèle GGUF","Depuis les fichiers",()->{dialog.dismiss();pick.performClick();});
        LinearLayout audio=group(list,"Audio");
        row(audio,"mic","Modèle de transcription Vosk",Attachments.speechModel(this).isDirectory()?"Installé":"Importer un modèle vocal",()->{dialog.dismiss();speechAction.performClick();});
        showFullPage(dialog);
    }

    private void showPerformanceSettings(){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page("Performances",false,list,this::showSettingsPage);
        LinearLayout engine=group(list,"Moteur local");
        InferencePolicy policy=inferencePolicy();
        row(engine,"gauge","Mode de calcul",InferencePolicy.title(performanceMode())+" · "+policy.threads+" thread(s) de calcul",()->{
            String[] modes={InferencePolicy.AUTO,InferencePolicy.ECO,InferencePolicy.FAST};
            String[] titles={"Automatique — équilibre","Économie — moins de consommation","Rapide — priorité au calcul"};
            int current=java.util.Arrays.asList(modes).indexOf(performanceMode());
            new android.app.AlertDialog.Builder(this).setTitle("Mode de calcul")
                .setSingleChoiceItems(titles,current,(choice,index)->{
                    getPreferences(0).edit().putString("performance-mode",modes[index]).apply();
                    releaseModelSoon();choice.dismiss();dialog.dismiss();showPerformanceSettings();
                }).setNegativeButton("Annuler",null).show();
        });
        row(engine,"test","Tester hors ligne","Vérifier le calcul sur l’appareil",()->{dialog.dismiss();if(model==null)state.setText("Importez un modèle GGUF pour le test.");else start(true);});
        row(engine,"bolt","Libérer le modèle de la mémoire","Vider le cache sans effacer les données",()->{dialog.dismiss();releaseModelSoon();state.setText("Libération du cache demandée.");});
        LinearLayout measured=group(list,"Mesures sur cet appareil");
        android.app.ActivityManager am=(android.app.ActivityManager)getSystemService(Context.ACTIVITY_SERVICE);
        if(am!=null){
            android.app.ActivityManager.MemoryInfo info=new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            row(measured,"ram","RAM système disponible",String.format(java.util.Locale.FRANCE,"%.2f Gio / %.2f Gio",info.availMem/1073741824.0,info.totalMem/1073741824.0),null);
        }
        row(measured,"cpu","Calcul CPU local",policy.threads+" thread(s) · contexte 2048 tokens",null);
        row(measured,"bolt","Cache de modèles",policy.cacheMs==0?"Désactivé":("Au plus "+(policy.cacheMs/1000)+" s après le calcul, si la RAM le permet"),null);
        TextView detail=MobileChrome.caption(this,"Les mesures sont prises à l’ouverture. Le mode économie d’Android et la température restent prioritaires. Aucun modèle n’est installé automatiquement.",13);
        detail.setPadding(dp(10),dp(14),dp(10),0);list.addView(detail);
        showFullPage(dialog);
    }

    private void showPrivacySettings(){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page("Confidentialité et données",false,list,this::showSettingsPage);
        LinearLayout privacy=group(list,"Sur cet appareil");
        for(String[] item:new String[][]{
            {"cpu","Calcul","Local, sans compte"},
            {"lock","Discussions et créations","Stockage privé de l’application"},
            {"storage","Espace disponible",(getFilesDir().getUsableSpace()/1048576)+" Mio"},
            {"globe","Internet","Bibliothèque et mises à jour uniquement"}
        })row(privacy,item[0],item[1],item[2],null);
        showFullPage(dialog);
    }

    private boolean autoUpdates(){return getPreferences(0).getBoolean("auto-updates",true);}
    private String bannerVersion(){
        String available=availableUpdate!=null&&availableUpdate.available?availableUpdate.version:"";
        if(("downloading".equals(updatePhase)||"verifying".equals(updatePhase))&&!activeUpdateVersion.isEmpty())return activeUpdateVersion;
        return UpdateBannerPolicy.version(installedVersion,available,stagedUpdateVersion);
    }
    private void refreshUpdateBanner(){
        if(updateBanner==null)return;
        String version=bannerVersion();
        boolean active="downloading".equals(updatePhase)||"verifying".equals(updatePhase);
        boolean visible=UpdateBannerPolicy.show(version,getPreferences(0).getString("dismissed-update",""),active);
        String phase=active?updatePhase:version.equals(stagedUpdateVersion)&&!version.isEmpty()?"ready":"available";
        String detail=active?("downloading".equals(phase)?updatePercent+" %":"Contrôle de la signature"):"ready".equals(phase)?"APK téléchargé · contrôle avant installation":
            availableUpdate!=null&&version.equals(availableUpdate.version)?String.format(java.util.Locale.FRANCE,"%.1f Mo",availableUpdate.size/1000000.0):"";
        refreshUpdateSettings(version);
        if(!visible){updateBanner.setVisibility(View.GONE);return;}
        if(!active&&"available".equals(phase)&&signatureMismatch()){
            phase="incompatible";detail="Certificat Android différent · installation à vérifier";
        }
        if(!active&&!updateError.isEmpty())detail=updateError;
        updateBanner.render(true,version,phase,detail,updatePercent,!busy&&!loadingConversation);
    }
    private boolean signatureMismatch(){
        return availableUpdate!=null&&availableUpdate.version.equals(bannerVersion())&&
            UpdateMetadata.certificateMismatch(installedCertificate,availableUpdate.certificate);
    }
    private void dismissUpdateBanner(){
        if(!"downloading".equals(updatePhase)&&!"verifying".equals(updatePhase)){
            getPreferences(0).edit().putString("dismissed-update",bannerVersion()).apply();
            refreshUpdateBanner();
        }
    }
    private void bannerAction(){
        if("downloading".equals(updatePhase)){
            cancelled.set(true);state.setText("Annulation du téléchargement…");return;
        }
        String version=bannerVersion();
        if(!UpdateBannerPolicy.show(version,getPreferences(0).getString("dismissed-update",""),false)){
            requestUpdateCheck(true);return;
        }
        if(busy||loadingConversation)return;
        if(!version.isEmpty()&&version.equals(stagedUpdateVersion)){installVerifiedUpdate();return;}
        if(availableUpdate!=null&&availableUpdate.available&&version.equals(availableUpdate.version)){
            ReleaseUpdate.Offer chosen=availableUpdate;
            if(signatureMismatch()){
                new android.app.AlertDialog.Builder(this).setTitle("Claude "+chosen.version+" disponible")
                    .setMessage("Le certificat annoncé pour cette release diffère de celui installé. Android risque de refuser la mise à jour. Ne désinstallez pas Claude : vos modèles et conversations pourraient être effacés. Une clé de signature permanente est nécessaire.")
                    .setPositiveButton("Voir la release",(a,b)->{
                        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/"+UpdateMetadata.REPO+"/releases/tag/v"+chosen.version)));}
                        catch(Exception e){Toast.makeText(this,"Navigateur indisponible",Toast.LENGTH_SHORT).show();}
                    }).setNegativeButton("Fermer",null).show();return;
            }
            new android.app.AlertDialog.Builder(this).setTitle("Claude "+chosen.version)
                .setMessage(String.format(java.util.Locale.FRANCE,"%.1f Mo · Télécharger le nouvel APK sans effacer les données ?",chosen.size/1000000.0))
                .setPositiveButton("Télécharger",(a,b)->downloadUpdate(chosen)).setNegativeButton("Plus tard",null).show();
        }
    }

    private String updateStatus(String version){
        if(checkingUpdate)return "Recherche de la dernière version…";
        if(!version.isEmpty())return "Claude "+version+" disponible"+(version.equals(getPreferences(0).getString("dismissed-update",""))?" · ignorée":"");
        if(!updateCheckError.isEmpty())return "Recherche indisponible · "+updateCheckError;
        if(!hasInternetRoute())return "Hors ligne · rechercher plus tard";
        if(updateChecked)return "Claude "+installedVersion+" · à jour";
        if(!autoUpdates())return "Recherche automatique désactivée";
        return "Vérification disponible";
    }
    private void refreshUpdateSettings(String version){
        if(updateSettingsStatus!=null){
            String status=updateStatus(version);
            if(!status.contentEquals(updateSettingsStatus.getText()))updateSettingsStatus.setText(status);
        }
        if(updateOfferRow!=null)updateOfferRow.setVisibility(version.isEmpty()?View.GONE:View.VISIBLE);
    }
    private void showUpdates(){
        if(busy)return;
        LinearLayout list=column();android.app.Dialog dialog=page("Mises à jour",false,list,this::showSettingsPage);
        LinearLayout app=group(list,"Version installée");
        TextView version=label("Claude "+installedVersion,22);version.setPadding(dp(16),dp(14),dp(16),dp(14));app.addView(version);
        LinearLayout actions=group(list,"Rechercher et installer");
        updateSettingsDialog=dialog;
        updateSettingsStatus=MobileChrome.caption(this,updateStatus(bannerVersion()),13);
        updateSettingsStatus.setPadding(dp(16),dp(10),dp(16),dp(8));app.addView(updateSettingsStatus);
        row(actions,"refresh","Rechercher une mise à jour","Vérifier la dernière release",()->checkForUpdate());
        updateOfferRow=MobileChrome.row(this,"update",MobileChrome.TONE_APP,"Afficher la bannière","Ouvrir la mise à jour disponible",()->{
            getPreferences(0).edit().remove("dismissed-update").apply();refreshUpdateBanner();dialog.dismiss();
        });
        actions.addView(updateOfferRow,new LinearLayout.LayoutParams(-1,-2));
        refreshUpdateSettings(bannerVersion());
        dialog.setOnDismissListener(d->{if(updateSettingsDialog==d){updateSettingsDialog=null;updateSettingsStatus=null;updateOfferRow=null;}});
        if(ReleaseUpdate.hasStaged(this))row(actions,"download","Installer la mise à jour téléchargée","Vérifier l’APK avant installation",()->{dialog.dismiss();installVerifiedUpdate();});
        LinearLayout preferences=group(list,"Préférences");
        personalSwitch(preferences,"update","Recherche automatique",autoUpdates(),enabled->{
            getPreferences(0).edit().putBoolean("auto-updates",enabled).apply();
            ui.removeCallbacks(updateTick);
            if(enabled){nextAutomaticCheck=0;requestUpdateCheck(false);}
            else refreshUpdateBanner();
        });
        TextView info=MobileChrome.caption(this,"Vérification au démarrage, au retour du réseau et pendant l’utilisation. La bannière apparaît uniquement pour une nouvelle version. Aucun téléchargement ni installation automatique.",13);
        info.setPadding(dp(10),dp(13),dp(10),0);list.addView(info);
        showFullPage(dialog);
    }

    private void checkForUpdate(){requestUpdateCheck(true);}
    private void scheduleUpdateCheck(long delay){
        ui.removeCallbacks(updateTick);
        if(foreground&&!isDestroyed()&&autoUpdates())ui.postDelayed(updateTick,Math.max(300,delay));
    }
    private void readUpdateMetadata(){
        if(updateMetadataRead)return;
        updateMetadataRead=true;
        updateChecks.execute(()->{
            String saved=ReleaseUpdate.stagedVersion(this);
            String certificate=ReleaseUpdate.installedCertificate(this);
            android.content.SharedPreferences pref=getPreferences(0);
            long checked=pref.getLong("update-cache-time",0),size=pref.getLong("update-cache-size",0);
            String version=pref.getString("update-cache-version",""),cert=pref.getString("update-cache-certificate","");
            ReleaseUpdate.Offer cached=UpdateBannerPolicy.cacheValid(checked,System.currentTimeMillis())&&UpdateMetadata.version(version)!=null&&size>0&&size<=UpdateMetadata.MAX_BYTES?
                new ReleaseUpdate.Offer(installedVersion,version,size,cert):null;
            ui.post(()->{
                if(isDestroyed())return;
                installedCertificate=certificate;
                if(stagedUpdateVersion.isEmpty())stagedUpdateVersion=saved;
                if(availableUpdate==null&&cached!=null){availableUpdate=cached;updateChecked=true;}
                refreshUpdateBanner();
            });
        });
    }
    private void requestUpdateCheck(boolean manual){
        if(isDestroyed())return;
        readUpdateMetadata();
        if(!manual&&(!foreground||!autoUpdates())){refreshUpdateBanner();return;}
        if(manual){
            getPreferences(0).edit().remove("dismissed-update").apply();
            updateError="";updateCheckError="";
        }
        if(!hasInternetRoute()){
            if(manual)updateCheckError="Connexion Internet nécessaire";
            refreshUpdateBanner();scheduleUpdateCheck(UpdateBannerPolicy.OFFLINE_RETRY);return;
        }
        long now=android.os.SystemClock.elapsedRealtime();
        if(!manual&&now<nextAutomaticCheck){scheduleUpdateCheck(nextAutomaticCheck-now);refreshUpdateBanner();return;}
        if(manual)manualUpdateCheck=true;
        if(checkingUpdate){refreshUpdateBanner();return;}
        // This worker is independent of generation/model loading. Checking a
        // small release document never reserves or interrupts the AI worker.
        checkingUpdate=true;refreshUpdateBanner();
        updateChecks.execute(()->{
            ReleaseUpdate.Offer offer=null;String failure="";
            try{offer=ReleaseUpdate.check(this);}catch(Exception e){failure=e.getMessage()==null?"GitHub inaccessible":e.getMessage();}
            final ReleaseUpdate.Offer result=offer;final String error=failure;
            if(result!=null)getPreferences(0).edit().putString("update-cache-version",result.version)
                .putString("update-cache-certificate",result.certificate).putLong("update-cache-size",result.size)
                .putLong("update-cache-time",System.currentTimeMillis()).apply();
            ui.post(()->{
                if(isDestroyed())return;
                boolean requested=manualUpdateCheck;manualUpdateCheck=false;checkingUpdate=false;
                long delay=UpdateBannerPolicy.delay(result!=null);
                nextAutomaticCheck=android.os.SystemClock.elapsedRealtime()+delay;
                if(requested||autoUpdates()){
                    if(result!=null){availableUpdate=result;updateChecked=true;updateCheckError="";}
                    else{updateChecked=false;updateCheckError=error.isEmpty()?"GitHub inaccessible":error;}
                }
                refreshUpdateBanner();scheduleUpdateCheck(delay);
                if(requested&&!busy){
                    if(result!=null)Toast.makeText(this,result.available?"Nouvelle version disponible":"Claude est à jour",Toast.LENGTH_SHORT).show();
                    else Toast.makeText(this,"Recherche indisponible : "+updateCheckError,Toast.LENGTH_LONG).show();
                }
            });
        });
    }
    private void registerUpdateNetwork(){
        if(updateNetworkCallback!=null)return;
        ConnectivityManager manager=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
        if(manager==null)return;
        ConnectivityManager.NetworkCallback cb=new ConnectivityManager.NetworkCallback(){
            private void changed(){
                ui.removeCallbacks(updateNetworkTick);ui.postDelayed(updateNetworkTick,500);
            }
            @Override public void onAvailable(Network n){changed();}
            @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities caps){changed();}
            @Override public void onLost(Network n){changed();}
        };
        try{manager.registerDefaultNetworkCallback(cb);updateNetworkCallback=cb;}
        catch(Exception ignored){}
    }
    private void unregisterUpdateNetwork(){
        ui.removeCallbacks(updateTick);ui.removeCallbacks(updateNetworkTick);
        ConnectivityManager.NetworkCallback cb=updateNetworkCallback;updateNetworkCallback=null;
        if(cb!=null)try{
            ConnectivityManager manager=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
            if(manager!=null)manager.unregisterNetworkCallback(cb);
        }catch(Exception ignored){}
    }

    private void downloadUpdate(ReleaseUpdate.Offer offer){
        if(busy)return;
        activeUpdateVersion=offer.version;updatePhase="downloading";updateError="";updatePercent=0;
        busy=true;cancelled.set(false);refresh();state.setText("Téléchargement de Claude "+offer.version+"…");
        worker.execute(()->{
            try{
                long[] last={-1000L};
                ReleaseUpdate.download(this,offer,cancelled::get,p->{
                    long now=android.os.SystemClock.elapsedRealtime();
                    if(p<100&&now-last[0]<250)return;
                    last[0]=now;
                    ui.post(()->{if(!isDestroyed()&&!cancelled.get()){updatePercent=p;refreshUpdateBanner();}});
                });
                ui.post(()->{
                    if(isDestroyed())return;
                    stagedUpdateVersion=offer.version;updatePhase="";updateError="";
                    finishJob("APK téléchargé et vérifié.");
                });
            }catch(Exception e){
                ui.post(()->{
                    if(isDestroyed())return;
                    updatePhase="";updateError=cancelled.get()?"Téléchargement annulé":e.getMessage()==null?"Téléchargement impossible":e.getMessage();
                    finishJob("Mise à jour · "+updateError);
                });
            }
        });
    }

    private void installVerifiedUpdate(){
        if(busy)return;
        activeUpdateVersion=stagedUpdateVersion;
        if(activeUpdateVersion.isEmpty())activeUpdateVersion=ReleaseUpdate.stagedVersion(this);
        updatePhase="verifying";updateError="";
        busy=true;cancelled.set(false);refresh();state.setText("Vérification de l’APK…");
        worker.execute(()->{
            try{
                String version=ReleaseUpdate.verifyStaged(this);
                ui.post(()->{
                    if(isDestroyed())return;
                    stagedUpdateVersion=version;updatePhase="";
                    finishJob("Claude "+version+" prêt à installer.");
                    if(cancelled.get()||!foreground)return;
                    if(!getPackageManager().canRequestPackageInstalls()){
                        new android.app.AlertDialog.Builder(this).setTitle("Autoriser l’installation")
                            .setMessage("Autorisez Claude à installer sa propre mise à jour, puis revenez dans l’application et appuyez sur Installer la mise à jour.")
                            .setPositiveButton("Ouvrir les réglages Android",(a,b)->{
                                try{startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())));}
                                catch(Exception e){state.setText("Autorisation indisponible sur cet appareil.");}
                            }).setNegativeButton("Plus tard",null).show();
                    }else{
                        try{startActivity(ReleaseUpdate.installIntent(this));}
                        catch(Exception e){state.setText("Installateur Android inaccessible.");}
                    }
                });
            }catch(Exception e){
                ui.post(()->{
                    if(isDestroyed())return;
                    updatePhase="";stagedUpdateVersion="";updateError=e.getMessage()==null?"APK non valide":e.getMessage();
                    finishJob("Installation bloquée · "+updateError);
                });
            }
        });
    }

    private LinearLayout createWelcome(){
        emptyState=column();
        emptyState.setGravity(android.view.Gravity.CENTER);
        emptyState.setPadding(dp(8),dp(20),dp(8),dp(20));
        ImageView emblem=new ImageView(this);
        emblem.setImageResource(R.drawable.welcome_mark);
        emblem.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        emptyState.addView(emblem,new LinearLayout.LayoutParams(dp(48),dp(48)));
        welcomeTitle=label("",25);
        welcomeTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));
        welcomeTitle.setLetterSpacing(-.025f);
        welcomeTitle.setGravity(android.view.Gravity.CENTER);
        welcomeTitle.setPadding(0,dp(16),0,dp(4));
        emptyState.addView(welcomeTitle,new LinearLayout.LayoutParams(-1,-2));
        welcomeDetail=MobileChrome.caption(this,"",13);
        welcomeDetail.setGravity(android.view.Gravity.CENTER);
        welcomeDetail.setPadding(dp(12),0,dp(12),0);
        emptyState.addView(welcomeDetail,new LinearLayout.LayoutParams(-1,-2));
        suggestion=button("",v->{
            String example;
            switch(workshop){
                case "Code":example="Écris une fonction Python qui retire les doublons en conservant l’ordre.";break;
                case "Image":example="Un lac alpin au coucher du soleil, ciel rose et pins.";break;
                case "Vidéo":example="Un soleil se lève lentement au-dessus des montagnes.";break;
                case "Musique":example="Une mélodie douce au piano, lente et apaisante.";break;
                default:example="Aide-moi à rédiger un e-mail de remerciement court et chaleureux.";
            }
            composeAgain(example,false);
        });
        MobileChrome.styleSuggestion(suggestion);
        // Let the two chips share a row only when both labels fit,
        // including accessibility font scaling, icons and split screen.
        LinearLayout ideas=new LinearLayout(this){
            @Override protected void onMeasure(int widthSpec,int heightSpec){
                int width=MeasureSpec.getSize(widthSpec);
                int needed=dp(12);
                for(int i=0;i<getChildCount();i++){
                    Button chip=(Button)getChildAt(i);
                    needed+=chip.getCompoundPaddingLeft()+chip.getCompoundPaddingRight()
                        +(int)Math.ceil(chip.getPaint().measureText(chip.getText().toString()));
                }
                boolean stacked=needed>width;
                int axis=stacked?VERTICAL:HORIZONTAL;
                if(axis!=getOrientation()){
                    setOrientation(axis);
                    LinearLayout.LayoutParams gap=(LinearLayout.LayoutParams)getChildAt(1).getLayoutParams();
                    gap.setMarginStart(stacked?0:dp(8));
                    gap.topMargin=stacked?dp(8):0;
                }
                super.onMeasure(widthSpec,heightSpec);
            }
        };
        ideas.setGravity(android.view.Gravity.CENTER);
        ideas.setPadding(0,dp(18),0,0);
        ideas.addView(suggestion,new LinearLayout.LayoutParams(-2,-2));
        alternative=button("",v->{
            String[] prompts={"Aide-moi à organiser ma semaine. Demande-moi mes priorités.",
                "Explique-moi pas à pas ce code : ","Un portrait au fusain sur papier crème, lumière douce.",
                "Un travelling lent au milieu des arbres, brume légère et lumière dorée.",
                "Un rythme de jazz feutré avec basse et batterie."};
            composeAgain(prompts[SwipeNavigation.index(workshop)],false);
        });
        MobileChrome.styleSuggestion(alternative);
        LinearLayout.LayoutParams next=new LinearLayout.LayoutParams(-2,-2);
        next.setMarginStart(dp(8));
        ideas.addView(alternative,next);
        emptyState.addView(ideas,new LinearLayout.LayoutParams(-1,-2));
        return emptyState;
    }

    private void updateWelcome(){
        if(emptyState==null||output==null)return;
        boolean visible=thread==null&&!busy&&output.length()==0;
        emptyState.setVisibility(visible?View.VISIBLE:View.GONE);
        if(!visible)return;
        String heading;
        switch(workshop){
            case "Code": heading="Qu'allons-nous coder ?";break;
            case "Image": heading="Imagine ton illustration";break;
            case "Vidéo": heading="Crée une scène animée";break;
            case "Musique": heading="Compose une mélodie";break;
            default: heading="Comment puis-je t’aider ?";
        }
        welcomeTitle.setText(heading);
        if(suggestion!=null){
            String[] examples={"Rédiger un e-mail","Écrire une fonction","Imaginer un paysage","Animer une scène","Composer au piano"};
            String[] more={"Organiser une semaine","Expliquer du code","Dessiner un portrait","Filmer une forêt","Créer un rythme"};
            int index=SwipeNavigation.index(workshop);
            String[] glyphs={"edit","code-brackets","photo","video","music"};
            String[] others={"calendar","book","edit","camera","sparkles"};
            suggestion.setText(examples[index]);
            alternative.setText(more[index]);
            MobileChrome.leading(suggestion,glyphs[index],MobileChrome.light?0xff137b57:0xff78d3ad,18);
            MobileChrome.leading(alternative,others[index],MobileChrome.light?0xff2868af:0xff89bafb,18);
        }
        welcomeDetail.setVisibility(model==null?View.VISIBLE:View.GONE);
        welcomeDetail.setText("Choisis un modèle dans la barre du bas");
    }

    private LinearLayout createWorkshopBar() {
        LinearLayout container=column();
        container.setPadding(dp(4),dp(4),dp(4),dp(4));
        container.setBackgroundColor(Color.TRANSPARENT);
        String[] names=SwipeNavigation.WORKSHOPS;
        for(int start=0;start<names.length;start+=3){
            LinearLayout bar=new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            container.addView(bar,new LinearLayout.LayoutParams(-1,-2));
            for(int i=start;i<Math.min(start+3,names.length);i++){
                String title=names[i];
                Button tab=workshopButton(title,MobileChrome.SELECTED,MobileChrome.SELECTED);
                tab.setTextSize(13);tab.setSingleLine(true);
                tab.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tab.setPadding(dp(4),dp(6),dp(4),dp(6));
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(48),1);
                params.setMargins(dp(2),dp(2),dp(2),dp(2));
                bar.addView(tab,params);tabs.put(title,tab);
            }
        }
        return container;
    }

    private Button workshopButton(String title, int highlight, int base) {
        Button tab = button(title, view -> { if(!busy&&!loadingConversation){select(title);closeHistoryNow();} });
        tab.setMinHeight(dp(48));
        tab.setMinimumHeight(dp(48));
        tab.setPadding(dp(8), dp(7), dp(8), dp(7));
        tab.setTextColor(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_selected}, {}},
                new int[]{0xff858997, MobileChrome.TEXT, MobileChrome.MUTED}));
        tab.setBackgroundTintList(null);
        tab.setStateListAnimator(null);
        StateListDrawable surface = new StateListDrawable();
        surface.addState(new int[]{android.R.attr.state_selected},MobileChrome.round(this,24,highlight));
        surface.addState(new int[]{}, glassGradient(18, Color.TRANSPARENT, Color.TRANSPARENT));
        Drawable mask = glassGradient(18, Color.WHITE, Color.WHITE);
        tab.setBackground(new RippleDrawable(ColorStateList.valueOf(MobileChrome.rippleColor()), surface, mask));
        return tab;
    }

    private GradientDrawable glassGradient(int radius, int... colors) {
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        surface.setCornerRadius(dp(radius));
        return surface;
    }

    private void restoreChatPosition(){
        if(chatScroll==null)return;
        chatScroll.animate().cancel();
        chatScroll.setAlpha(1f);
        if(android.animation.ValueAnimator.areAnimatorsEnabled()){
            chatScroll.animate().translationX(0f).setDuration(150)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.7f)).start();
        }else chatScroll.setTranslationX(0f);
    }
    private void select(String selected){select(selected,-1f);}
    private static String modelKey(String kind){
        switch(kind){
            case "Code":return "model-code";
            case "Image":return "model-image";
            case "Vidéo":return "model-video";
            case "Musique":return "model-music";
            default:return "model-text";
        }
    }

    private String modelName(String kind){
        android.content.SharedPreferences prefs=getPreferences(0);
        return prefs.getString(modelKey(kind),prefs.getString("model",""));
    }

    private File workshopModel(String kind){
        String name=modelName(kind);
        if(!name.endsWith(".gguf")||!name.equals(new File(name).getName()))return null;
        File saved=new File(getFilesDir(),"models/"+name);
        return saved.isFile()?saved:null;
    }

    private void restoreWorkshopModel(){
        File saved=workshopModel(workshop);
        if(model!=null&&!model.equals(saved))releaseModelSoon();
        model=saved;
    }

    private void select(String selected,float entryDistance) {
        if(SwipeNavigation.index(selected)<0)return;
        boolean changed=!workshop.equals(selected);
        int direction=Integer.compare(SwipeNavigation.index(selected),SwipeNavigation.index(workshop));
        if(changed){
            if(busy||loadingConversation)return;
            inactiveThreads.put(workshop,thread);
            inactiveDrafts.put(workshop,prompt.getText().toString());
            newConversation();
        }
        workshop=selected;code=selected.equals("Code");
        if(changed){
            restoreWorkshopModel();
            modelLabel.setText(model==null?"Choisir un modèle ▾":display(model)+" ▾");
        }
        if(changed){
            thread=inactiveThreads.remove(selected);
            String draft=inactiveDrafts.remove(selected);
            if(draft!=null){prompt.setText(draft);prompt.setSelection(prompt.length());}
            if(thread!=null){
                renderMessages();
                if(media()){File file=new File(creation(thread),"creation."+MediaWorkshop.extension(workshop));if(file.isFile())preview(file);}
            }
        }
        for(java.util.Map.Entry<String,Button> tab:tabs.entrySet()){
            tab.getValue().setSelected(selected.equals(tab.getKey()));tab.getValue().setEnabled(!busy);
        }
        String hint=selected.equals("Image")?"Décrivez une illustration vectorielle…":selected.equals("Vidéo")?"Décrivez une scène animée de 3 secondes…":selected.equals("Musique")?"Décrivez une mélodie instrumentale…":selected.equals("Code")?"Décris ton projet…":"Pose une question…";
        prompt.setHint(hint);
        if (thread == null) conversationTitle.setText(workshop);
        updateWelcome();
        if(changed&&chatScroll!=null){
            chatScroll.animate().cancel();chatScroll.setAlpha(1f);chatScroll.setTranslationX(0);
            if(android.animation.ValueAnimator.areAnimatorsEnabled()){
                float distance=entryDistance>=0f?entryDistance:Math.min(dp(116),chatScroll.getWidth()*.30f);
                chatScroll.setTranslationX(direction*distance);
                chatScroll.animate().translationX(0).setDuration(210)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
            }
        }
    }
    private NetworkCapabilities networkCapabilities(){
        ConnectivityManager cm=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
        return cm==null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
    }
    private boolean hasInternetRoute(){
        NetworkCapabilities caps=networkCapabilities();
        return caps!=null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }
    private void refreshNetwork(){
        NetworkCapabilities caps=networkCapabilities();
        if(caps==null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)){
            connection.setText("Hors ligne · modèles installés utilisables");
        }else if(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)){
            connection.setText("En ligne · calcul toujours local");
        }else{
            connection.setText("Internet non vérifié · calcul toujours local");
        }
    }
    @Override protected void onResume(){
        super.onResume();foreground=true;if(connection!=null)refreshNetwork();if(activeStream!=null){parkedStream=false;signalStream();}
        boolean online=hasInternetRoute();
        if(online&&!updateWasOnline)nextAutomaticCheck=0;
        updateWasOnline=online;
        registerUpdateNetwork();readUpdateMetadata();scheduleUpdateCheck(300);
    }
    @Override protected void onStop(){
        foreground=false;unregisterUpdateNetwork();
        if(replyCursor!=null)replyCursor.hide();
        fingerOnChat=false;resetMotion();
        frames.removeFrameCallback(streamTick);streamScheduled.set(false);
        clearFollow();
        if(player!=null){player.release();player=null;}
        if(videoPreview!=null&&videoPreview.isPlaying())videoPreview.pause();
        releaseModelSoon();
        super.onStop();
    }
    @Override public void onTrimMemory(int level){super.onTrimMemory(level);if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)releaseModelSoon();}
    @Override public void onLowMemory(){super.onLowMemory();releaseModelSoon();}
    private void updateSendButton(){
        if(run==null)return;
        String text=prompt.getText().toString().trim();
        boolean ready=!busy&&!loadingConversation&&!text.isEmpty()
            &&((nativeReady&&model!=null)||(!media()&&personal!=null&&personal.handles(text)));
        run.setEnabled(ready);
        run.setAlpha(ready?1f:.45f);
    }

    private void refresh(){modelLabel.setText(model==null?"Choisir un modèle ▾":display(model)+" ▾");modelLabel.setContentDescription("Modèles locaux");modelLabel.setEnabled(!busy);run.setVisibility(busy?View.GONE:View.VISIBLE);stop.setVisibility(busy?View.VISIBLE:View.GONE);updateSendButton();pick.setEnabled(!busy);download.setEnabled(!busy);if(attachmentButton!=null)attachmentButton.setEnabled(!busy&&!loadingConversation);stop.setEnabled(busy);select(workshop);refreshUpdateBanner();if(!nativeReady)state.setText("Moteur natif non chargé. La génération est indisponible.");}
    @Override protected void onActivityResult(int req,int result,Intent data){super.onActivityResult(req,result,data);
        if(req==IMPORT_SKILL||req==IMPORT_PLUGIN){
            if(result==RESULT_OK&&data!=null&&data.getData()!=null)importPersonal(data.getData(),req==IMPORT_SKILL?"skills":"plugins");
            return;
        }
        if(req==43){
            File source=exporting;exporting=null;
            if(result!=RESULT_OK||source==null||data==null||data.getData()==null)return;
            if(busy)return;
            Uri destination=data.getData();
            busy=true;cancelled.set(false);refresh();state.setText("Export de la création…");
            worker.submit(()->{
                try{
                    try(InputStream in=new BufferedInputStream(new FileInputStream(source));
                        OutputStream raw=getContentResolver().openOutputStream(destination,"wt")){
                        if(raw==null)throw new IOException("Destination inaccessible");
                        byte[] chunk=new byte[65536];
                        for(int n;(n=in.read(chunk))!=-1;){
                            if(cancelled.get())throw new IOException("Export annulé ; fichier de destination éventuellement incomplet");
                            raw.write(chunk,0,n);
                        }
                        raw.flush();
                    }
                    ui.post(()->finishJob("Création exportée."));
                }catch(Exception e){ui.post(()->finishJob("Export impossible · "+e.getMessage()));}
            });return;
        }
        if(req==CAPTURE_PHOTO){
            File photo=cameraCapture;cameraCapture=null;
            if(photo!=null){
                if(result==RESULT_OK&&photo.length()>0)importAttachment(CameraAttachmentProvider.uri(this,photo),photo);
                else{removeCameraPhoto(photo);if(result==RESULT_OK)state.setText("Aucune photo reçue.");}
            }
            return;
        }
        if(req==41){
            if(result==RESULT_OK&&data!=null&&data.getData()!=null)importAttachment(data.getData(),null);
            return;
        }
        if(req==42){
            if(result==RESULT_OK&&data!=null&&data.getData()!=null&&!busy){
                Uri uri=data.getData();busy=true;cancelled.set(false);refresh();state.setText("Import du modèle vocal…");
                worker.submit(()->{
                    try{Attachments.installSpeech(this,uri,cancelled::get);runOnUiThread(()->finishJob("Modèle vocal installé."));}
                    catch(Exception e){runOnUiThread(()->finishJob("Modèle vocal · "+e.getMessage()));}
                });
            }
            return;
        }
        if(req!=PICK||result!=RESULT_OK||data==null||data.getData()==null||busy)return;
        Uri uri=data.getData();
        busy=true;
        cancelled.set(false);
        refresh();
        state.setText("Import local en cours…");
        worker.submit(()->{
            try{
                String displayName=uri.getLastPathSegment();
                long size=-1;
                String[] columns={android.provider.OpenableColumns.DISPLAY_NAME,android.provider.OpenableColumns.SIZE};
                try(android.database.Cursor cursor=getContentResolver().query(uri,columns,null,null,null)){
                    if(cursor!=null&&cursor.moveToFirst()){
                        int nameColumn=cursor.getColumnIndex(columns[0]), sizeColumn=cursor.getColumnIndex(columns[1]);
                        if(nameColumn>=0&&!cursor.isNull(nameColumn))displayName=cursor.getString(nameColumn);
                        if(sizeColumn>=0&&!cursor.isNull(sizeColumn))size=cursor.getLong(sizeColumn);
                    }
                }catch(IllegalArgumentException ignored){
                    // Some providers only expose a stream, without optional metadata.
                }
                final String filename=displayName==null||displayName.trim().isEmpty()?"Modèle GGUF":displayName;
                if(!ModelFiles.standalone(filename))
                    throw new IOException("Sélectionnez un GGUF complet, sans fichier de projection ni partie numérotée.");
                InputStream in=getContentResolver().openInputStream(uri);
                if(in==null)throw new IOException("Fichier inaccessible");
                File dest=ModelFiles.copy(in,new File(getFilesDir(),"models"),cancelled::get,size,percent->
                    ui.post(()->{if(!isDestroyed()&&!cancelled.get())state.setText("Import local · "+percent+" %");}));
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    useModel(dest,filename);
                    finishJob("Modèle importé et sélectionné.");
                });
            }catch(Exception e){runOnUiThread(()->finishJob("Import · "+e.getMessage()));}
        });
    }
    private void runPersonalCommand(String q){
        final String kind=workshop,next=thread==null?java.util.UUID.randomUUID().toString():thread;
        busy=true;cancelled.set(false);refresh();state.setText("Outil local…");
        stop.setEnabled(false);
        worker.execute(()->{
            try{
                String result=personal.command(q);
                if(result==null)throw new IOException("Commande inconnue");
                conversations.add(kind,next,q,result);
                ui.post(()->{
                    if(isDestroyed())return;
                    if(thread==null)conversationTitle.setText(q);
                    thread=next;addQuestion(q);addAnswer(result,q,-1);prompt.setText("");finishJob("Outil local · terminé");followBottom(true);
                });
            }catch(Exception e){ui.post(()->finishJob("Outil local · "+e.getMessage()));}
        });
    }
    private void start(boolean test){
        if(busy||loadingConversation)return;
        String q=test?(media()?(workshop.equals("Musique")?"Une mélodie au piano":"Un soleil sur la mer"):"Réponds OK."):prompt.getText().toString().trim();
        if(q.isEmpty()){state.setText("Écris une demande.");return;}
        if(q.length()>6000){state.setText("Demande trop longue pour ce profil.");return;}
        if(!test&&!media()&&personal.handles(q)){runPersonalCommand(q);return;}
        if(!nativeReady||model==null){state.setText("Choisissez un modèle local.");return;}
        final File selected=model;
        final boolean creating=media(), coding=code;
        final String kind=workshop, previousThread=thread;
        final String nextThread=previousThread==null?java.util.UUID.randomUUID().toString():previousThread;
        final InferencePolicy policy=inferencePolicy();
        final boolean retain=canCache(selected,creating,policy);
        final String cacheKey=selected.getAbsolutePath()+":"+selected.length()+":"+selected.lastModified();
        final ResponseBuffer buffer=creating?null:new ResponseBuffer(this::signalStream);
        ui.removeCallbacks(expireCache);
        // Leave the composer available for the next draft. Keep a fallback
        // for cancellation, failed inference and Android process recreation.
        if(!test&&prompt.hasFocus()){
            hideKeyboard();
            prompt.clearFocus();
        }
        busy=true;cancelled.set(false);resetStop();refresh();
        output.setText("");
        state.setText("Calcul local…");
        final TextView pendingQuestion;
        final TextView pendingAnswer;
        if(!creating&&!test){
            submittedDraft=prompt.getText().toString();
            prompt.setText("");
            pendingQuestion=addQuestion(q);
            pendingAnswer=addAnswer("",q,-1);
            if(previousThread==null)conversationTitle.setText(q);
        }else{
            pendingQuestion=null;
            pendingAnswer=creating?null:output;
        }
        if(buffer!=null){
            // Keep coarser single updates under battery / thermal pressure.
            revealInterval=policy.chatSnapshotMs()<=166?policy.chatSnapshotMs():0;
            resetMotion();scrollLogged=false;
            parkedStream=false;
            catchUpStream=false;
            activeStream=buffer;
            liveAnswer=pendingAnswer;
            liveAnswer.setTextIsSelectable(false);
            liveAnswer.setText("",TextView.BufferType.EDITABLE);
            if(!test&&revealInterval>0)replyCursor=new ReplyCursor(liveAnswer,dp(8));
            streamShown=false;
            streamAccepting=true;
            followBottom(true);
        }
        worker.submit(()->{
            try{
                String context=creating||test?"":personal.context();
                String recent=previousThread==null||test?"":conversations.recent(previousThread,context.isEmpty()?2200:1200);
                String request=creating?MediaWorkshop.instructions(kind)+q:recent+context+(coding?"Réponds avec du code et des explications utiles :\n"+q:q);
                byte[] result=generateNative(selected.getAbsolutePath(),request.getBytes(StandardCharsets.UTF_8),creating?1024:384,policy.threads,policy.batch,policy.poll,buffer!=null?policy.chatSnapshotMs():policy.snapshotMs,creating?MediaWorkshop.grammar(kind):null,cacheKey,retain,buffer);
                if(cancelled.get())throw new IOException("Génération annulée");
                if(result==null)throw new IOException("Réponse locale indisponible");
                String answer=new String(result,StandardCharsets.UTF_8);
                if(creating){
                    String id=java.util.UUID.randomUUID().toString();
                    File dir=creation(id);
                    File file=MediaWorkshop.render(dir,kind,answer,cancelled::get);
                    try{conversations.add(kind,id,q,file.getName());}catch(Exception e){Attachments.erase(dir);throw e;}
                    runOnUiThread(()->{
                        if(isDestroyed())return;
                        thread=id;renderMessages();preview(file);
                        finishJob("Création enregistrée · "+file.getName());
                        scheduleCacheRelease(retain);
                    });
                    return;
                }
                if(!test)conversations.add(kind,nextThread,q,answer);
                CharSequence formatted=test?answer:formatReply(answer);
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    boolean follow=nearBottom()&&motion.delay(android.os.SystemClock.uptimeMillis())==0;
                    endStream();
                    if(!test){
                        thread=nextThread;
                        displayReply(pendingAnswer,answer,formatted);
                        submittedDraft="";
                    }else output.setText(answer);
                    finishJob(test?"Test local réussi.":"Génération terminée · réponse locale.");
                    followBottom(follow);
                    scheduleCacheRelease(retain);
                });
            }catch(Exception e){
                releaseNativeCache();
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    endStream();
                    if(pendingQuestion!=null){
                        messages.removeView(pendingQuestion);
                        if(prompt.length()==0){
                            prompt.setText(submittedDraft);
                            prompt.setSelection(prompt.length());
                        }
                        submittedDraft="";
                        if(previousThread==null)conversationTitle.setText(workshop);
                    }
                    if(pendingAnswer!=null&&pendingAnswer!=output)messages.removeView((View)pendingAnswer.getParent());
                    if(test)output.setText("");
                    finishJob(cancelled.get()?"Génération annulée.":"Génération : "+e.getMessage());
                });
            }
        });
    }
    private void finishJob(String s){if(isDestroyed())return;busy=false;state.setText(s);refresh();}
    @Override protected void onDestroy(){
        if(pauseTransfer!=null&&pauseTransfer.getVisibility()==View.VISIBLE&&!cancelled.get())pauseModel.set(true);
        cancelled.set(true);
        foreground=false;unregisterUpdateNetwork();
        fingerOnChat=false;resetMotion();
        if(drawer!=null)closeHistoryNow();
        if(chatScroll!=null)chatScroll.animate().cancel();
        closeWebServer();
        updateChecks.shutdownNow();
        clearFollow();
        ui.removeCallbacksAndMessages(null);
        endStream();
        if(nativeReady)stopNative();
        if(player!=null)player.release();
        if(videoPreview!=null)videoPreview.stopPlayback();
        // Queue cleanup after any outstanding inference or import; never wait
        // for the native lock or SQLite on the main thread.
        if(!worker.isShutdown()){
            worker.execute(()->{
                if(nativeReady)releaseNativeCache();
                if(conversations!=null)conversations.close();
            });
            worker.shutdown();
        }
        super.onDestroy();
    }
}
