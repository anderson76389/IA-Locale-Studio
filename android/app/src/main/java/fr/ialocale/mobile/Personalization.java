package fr.ialocale.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class Personalization {
    private final SharedPreferences prefs;
    Personalization(Context c){prefs=c.getSharedPreferences("claude-assistant",Context.MODE_PRIVATE);}
    boolean enabled(String kind){return prefs.getBoolean("enable-"+kind,true);}
    void enabled(String kind,boolean value){prefs.edit().putBoolean("enable-"+kind,value).apply();}
    synchronized List<AssistantContext.Entry> list(String kind){
        ArrayList<AssistantContext.Entry> list=new ArrayList<>();
        try{
            JSONArray values=new JSONArray(prefs.getString(kind,"[]"));
            for(int i=0;i<Math.min(values.length(),AssistantContext.MAX_ENTRIES);i++){
                JSONObject v=values.getJSONObject(i);
                list.add(AssistantContext.entry(v.getString("id"),v.getString("name"),v.getString("content"),v.optBoolean("enabled",true)));
            }
        }catch(Exception e){throw new IllegalStateException("Données de personnalisation illisibles.",e);}
        return list;
    }
    private void save(String kind,List<AssistantContext.Entry> entries){
        try{
            JSONArray array=new JSONArray();
            for(AssistantContext.Entry e:entries)array.put(new JSONObject().put("id",e.id).put("name",e.name).put("content",e.content).put("enabled",e.enabled));
            prefs.edit().putString(kind,array.toString()).apply();
        }catch(Exception e){throw new IllegalStateException("Enregistrement impossible.",e);}
    }
    synchronized void put(String kind,AssistantContext.Entry entry){
        List<AssistantContext.Entry> values=list(kind);
        values.removeIf(x->x.id.equals(entry.id));
        if(values.size()>=AssistantContext.MAX_ENTRIES)throw new IllegalArgumentException("40 éléments maximum par catégorie.");
        if("plugins".equals(kind)){
            if(!LocalTools.commandName(entry.name)||!LocalTools.operation(entry.content)||isBuiltIn(entry.name))throw new IllegalArgumentException("Commande ou opération non autorisée.");
            for(AssistantContext.Entry old:values)if(old.name.equals(entry.name))throw new IllegalArgumentException("Commande déjà utilisée.");
        }
        values.add(entry);save(kind,values);
    }
    synchronized void remove(String kind,String id){
        List<AssistantContext.Entry> values=list(kind);values.removeIf(e->e.id.equals(id));save(kind,values);
    }
    synchronized void clear(String kind){prefs.edit().remove(kind).apply();}
    String context(){return AssistantContext.build(enabled("memory"),enabled("skills"),list("memory"),list("skills"));}
    boolean builtInEnabled(String name){return prefs.getBoolean("plugin-"+name,true);}
    void builtInEnabled(String name,boolean value){prefs.edit().putBoolean("plugin-"+name,value).apply();}
    static boolean isBuiltIn(String name){return "calcul".equals(name)||"date".equals(name)||"texte".equals(name);}
    boolean handles(String prompt){
        if(AssistantContext.remember(prompt)!=null)return true;
        if(!prompt.startsWith("/"))return false;
        String name=prompt.substring(1).split("\\s+",2)[0].toLowerCase(Locale.ROOT);
        if(isBuiltIn(name))return true;
        for(AssistantContext.Entry e:list("plugins"))if(e.name.equals(name))return true;
        return false;
    }
    synchronized String command(String prompt){
        String memory=AssistantContext.remember(prompt);
        if(memory!=null){
            if(!enabled("memory"))return "La mémoire est désactivée. Activez-la dans les paramètres.";
            if(memory.isEmpty())return "Indiquez une information à mémoriser.";
            String title=memory.length()>60?memory.substring(0,60)+"…":memory;
            put("memory",AssistantContext.entry(null,title,memory,true));return "Information mémorisée : "+memory;
        }
        if(!prompt.startsWith("/"))return null;
        String[] parts=prompt.substring(1).split("\\s+",2);
        String name=parts[0].toLowerCase(Locale.ROOT),arg=parts.length==2?parts[1]:"";
        if(!enabled("plugins"))return handles(prompt)?"Les plugins sont désactivés.":null;
        if(isBuiltIn(name)){
            if(!builtInEnabled(name))return "Ce plugin est désactivé.";
            if(name.equals("calcul"))return LocalTools.calculate(arg);
            if(name.equals("date"))return LocalTools.date();
            return LocalTools.stats(arg);
        }
        for(AssistantContext.Entry e:list("plugins"))if(e.name.equals(name))
            return e.enabled?LocalTools.transform(e.content,arg):"Ce plugin est désactivé.";
        return null;
    }
}
