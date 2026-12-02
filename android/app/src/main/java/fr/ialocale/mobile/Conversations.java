package fr.ialocale.mobile;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;

final class Conversations extends SQLiteOpenHelper {
    Conversations(Context context) { super(context,"discussions.db",null,2); }
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE turns (id INTEGER PRIMARY KEY, category TEXT, thread TEXT, prompt TEXT, answer TEXT)");
        indexes(db);
    }
    private void indexes(SQLiteDatabase db){
        db.execSQL("CREATE INDEX IF NOT EXISTS turns_thread_id ON turns(thread,id)");
        db.execSQL("CREATE INDEX IF NOT EXISTS turns_category_thread_id ON turns(category,thread,id)");
    }
    public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion) {
        if(oldVersion<2)indexes(db);
    }
    void add(String category,String thread,String prompt,String answer) {
        ContentValues values=new ContentValues();
        values.put("category",category); values.put("thread",thread);
        values.put("prompt",prompt); values.put("answer",answer);
        getWritableDatabase().insertOrThrow("turns",null,values);
    }
    ArrayList<String[]> list(String category) {
        ArrayList<String[]> rows=new ArrayList<>();
        String sql = "SELECT first.thread, first.prompt FROM turns first JOIN " +
                "(SELECT thread, MIN(id) AS start_id, MAX(id) AS last_id FROM turns WHERE category=? GROUP BY thread) recent " +
                "ON first.id=recent.start_id ORDER BY recent.last_id DESC";
        try(Cursor c=getReadableDatabase().rawQuery(sql,new String[]{category})) {
            while(c.moveToNext())rows.add(new String[]{c.getString(0),c.getString(1)});
        }
        return rows;
    }
    static final class Turn {
        final long id;
        final String prompt,answer;
        Turn(long id,String prompt,String answer){this.id=id;this.prompt=prompt;this.answer=answer;}
    }
    static final class Page {
        final ArrayList<Turn> turns;
        final boolean hasOlder;
        final String title;
        Page(ArrayList<Turn> turns,boolean hasOlder,String title){
            this.turns=turns;this.hasOlder=hasOlder;this.title=title;
        }
    }

    // Keyset paging uses the existing (thread,id) index, without OFFSET
    // scans or loading every historical answer at once.
    Page page(String thread,long before,int limit){
        if(limit<1||limit>64)throw new IllegalArgumentException("Invalid page size");
        ArrayList<Turn> result=new ArrayList<>(limit+1);
        SQLiteDatabase db=getReadableDatabase();
        try(Cursor c=db.rawQuery("SELECT id,prompt,answer FROM turns WHERE thread=? AND id<? ORDER BY id DESC LIMIT ?",
                new String[]{thread,Long.toString(before),Integer.toString(limit+1)})){
            while(c.moveToNext())result.add(new Turn(c.getLong(0),c.getString(1),c.getString(2)));
        }
        boolean more=result.size()>limit;
        if(more)result.remove(result.size()-1);
        java.util.Collections.reverse(result);
        String title=null;
        if(before==Long.MAX_VALUE){
            try(Cursor c=db.rawQuery("SELECT prompt FROM turns WHERE thread=? ORDER BY id LIMIT 1",new String[]{thread})){
                if(c.moveToFirst())title=c.getString(0);
            }
        }
        return new Page(result,more,title);
    }
    String recent(String thread,int maxChars){
        StringBuilder text=new StringBuilder();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT prompt, answer FROM turns WHERE thread=? ORDER BY id DESC",new String[]{thread})){
            while(c.moveToNext()&&text.length()<maxChars){
                String turn="Vous · "+c.getString(0)+"\nStudio · "+c.getString(1)+"\n\n";
                int room=maxChars-text.length();
                text.insert(0,turn.substring(Math.max(0,turn.length()-room)));
            }
        }
        return text.toString();
    }
    void remove(String thread) {getWritableDatabase().delete("turns","thread=?",new String[]{thread});}
}
