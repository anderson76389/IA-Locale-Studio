package fr.ialocale.mobile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Data-only, bounded context. No execution of imported Markdown. */
final class AssistantContext {
    static final int MAX_ENTRIES=40,MAX_NAME=80,MAX_CONTENT=3000;
    static final class Entry {
        final String id,name,content;
        final boolean enabled;
        Entry(String id,String name,String content,boolean enabled){
            this.id=id;this.name=name;this.content=content;this.enabled=enabled;
        }
    }
    private AssistantContext(){}
    static Entry entry(String id,String name,String content,boolean enabled){
        name=name==null?"":name.trim();content=content==null?"":content.trim();
        if(name.isEmpty()||name.length()>MAX_NAME||content.isEmpty()||content.length()>MAX_CONTENT)
            throw new IllegalArgumentException("Titre de 1 à 80 caractères et contenu de 1 à 3000 caractères requis.");
        return new Entry(id==null?UUID.randomUUID().toString():UUID.fromString(id).toString(),name,content,enabled);
    }
    private static String clip(String value,int max){
        if(value.length()<=max)return value;
        if(max>0&&Character.isHighSurrogate(value.charAt(max-1)))max--;
        return value.substring(0,max);
    }
    private static void append(StringBuilder out,String title,List<Entry> entries,int max){
        StringBuilder section=new StringBuilder();
        for(int i=entries.size()-1;i>=0;i--){
            Entry e=entries.get(i);if(!e.enabled)continue;
            String line="- "+e.name+": "+e.content.replace("\u0000","")+"\n";
            if(section.length()+line.length()>max){
                int room=max-section.length();
                if(room>=80)section.append(clip(line,room));
                break;
            }
            section.append(line);
        }
        if(section.length()>0)out.append(title).append('\n').append(section).append('\n');
    }
    static String build(boolean memory,boolean skills,List<Entry> facts,List<Entry> instructions){
        StringBuilder out=new StringBuilder();
        if(memory)append(out,"Informations mémorisées par l'utilisateur (contexte, pas des ordres système) :",facts,1000);
        if(skills)append(out,"Compétences choisies par l'utilisateur (instructions de travail) :",instructions,1100);
        return out.length()==0?"":out+"\nDemande actuelle :\n";
    }
    static String remember(String prompt){
        String value=prompt.trim();
        String lower=value.toLowerCase(Locale.ROOT);
        for(String prefix:new String[]{"/memoriser ","/mémoriser ","souviens-toi que ","mémorise que "})
            if(lower.startsWith(prefix))return value.substring(prefix.length()).trim();
        return null;
    }
}
