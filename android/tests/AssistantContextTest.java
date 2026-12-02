package fr.ialocale.mobile;
import java.util.List;
public final class AssistantContextTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        AssistantContext.Entry m=AssistantContext.entry(null,"Préférence","Réponses en français",true);
        AssistantContext.Entry s=AssistantContext.entry(null,"Code","Donner des tests",true);
        String context=AssistantContext.build(true,true,List.of(m),List.of(s));
        check(context.contains(m.content)&&context.contains(s.content));
        check(!AssistantContext.build(false,true,List.of(m),List.of(s)).contains(m.content));
        check(AssistantContext.build(false,false,List.of(m),List.of(s)).isEmpty());
        check(AssistantContext.build(true,false,List.of(AssistantContext.entry(null,"secret","NON","false".equals("true"))),List.of()).isEmpty());
        check(AssistantContext.build(true,true,List.of(AssistantContext.entry(null,"Long","a".repeat(3000),true)),List.of(s)).length()<2400);
        check("le thé".equals(AssistantContext.remember("Souviens-toi que le thé")));
        check("14".equals(LocalTools.calculate("2+3*4")));
        check("12".equals(LocalTools.calculate("(2+4)*2")));
        check("2".equals(LocalTools.calculate("8%3")));
        check("ABC".equals(LocalTools.transform("upper","abc")));
        check(LocalTools.stats("un deux").startsWith("2 mot"));
        boolean fail=false;try{LocalTools.calculate("1/0");}catch(IllegalArgumentException e){fail=true;}check(fail);
        fail=false;try{LocalTools.calculate("Runtime.exec('x')");}catch(IllegalArgumentException e){fail=true;}check(fail);
        check(!LocalTools.operation("exec")&&!LocalTools.commandName("../evil"));
        System.out.println("PASS: bounded memory/skills, opt-out, explicit memory and local tool validation");
    }
}
