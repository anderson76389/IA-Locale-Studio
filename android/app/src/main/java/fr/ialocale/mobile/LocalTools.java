package fr.ialocale.mobile;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

/** Deterministic local tools; no JavaScript, process execution or network. */
final class LocalTools {
    private static final Pattern NAME=Pattern.compile("[a-z][a-z0-9_-]{1,23}");
    private LocalTools(){}
    static boolean commandName(String name){return NAME.matcher(name).matches();}
    static boolean operation(String op){
        return "upper".equals(op)||"lower".equals(op)||"trim".equals(op)||"count".equals(op)||"reverse".equals(op);
    }
    static String transform(String op,String text){
        if(text.length()>6000)throw new IllegalArgumentException("Texte trop long.");
        switch(op){
            case "upper":return text.toUpperCase(Locale.ROOT);
            case "lower":return text.toLowerCase(Locale.ROOT);
            case "trim":return text.trim();
            case "reverse":return new StringBuilder(text).reverse().toString();
            case "count":return stats(text);
            default:throw new IllegalArgumentException("Opération non autorisée.");
        }
    }
    static String stats(String text){
        int words=text.trim().isEmpty()?0:text.trim().split("\\s+").length;
        return words+" mot(s) · "+text.codePointCount(0,text.length())+" caractère(s)";
    }
    static String date(){
        return ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy · HH:mm z",Locale.FRANCE));
    }
    static String calculate(String text){
        if(text.isEmpty()||text.length()>256)throw new IllegalArgumentException("Expression de 256 caractères maximum.");
        Parser p=new Parser(text);double value=p.expression(0);p.space();
        if(p.index!=text.length()||!Double.isFinite(value))throw new IllegalArgumentException("Expression invalide ou résultat non fini.");
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }
    private static final class Parser{
        final String s;int index;
        Parser(String s){this.s=s;}
        void space(){while(index<s.length()&&Character.isWhitespace(s.charAt(index)))index++;}
        boolean take(char ch){space();if(index<s.length()&&s.charAt(index)==ch){index++;return true;}return false;}
        double expression(int depth){double v=term(depth);while(true){if(take('+'))v+=term(depth);else if(take('-'))v-=term(depth);else return v;}}
        double term(int depth){double v=factor(depth);while(true){if(take('*'))v*=factor(depth);else if(take('/')){double n=factor(depth);if(n==0)throw new IllegalArgumentException("Division par zéro.");v/=n;}else if(take('%')){double n=factor(depth);if(n==0)throw new IllegalArgumentException("Division par zéro.");v%=n;}else return v;}}
        double factor(int depth){
            if(depth>32)throw new IllegalArgumentException("Expression trop complexe.");
            if(take('+'))return factor(depth+1);if(take('-'))return -factor(depth+1);
            if(take('(')){double v=expression(depth+1);if(!take(')'))throw new IllegalArgumentException("Parenthèse manquante.");return v;}
            space();int start=index;
            while(index<s.length()&&((s.charAt(index)>='0'&&s.charAt(index)<='9')||s.charAt(index)=='.'||s.charAt(index)==','))index++;
            if(start==index)throw new IllegalArgumentException("Nombre attendu.");
            try{return Double.parseDouble(s.substring(start,index).replace(',','.'));}catch(NumberFormatException e){throw new IllegalArgumentException("Nombre invalide.");}
        }
    }
}
