package dev.impact.service;

import dev.impact.dto.ChangeDtos.*;
import org.springframework.stereotype.Component;
import java.util.*;
import java.util.regex.Pattern;

@Component
public class CandidateMatcher {
    public static final String VERSION="names-v1";
    private static final Set<String> STOP=Set.of("a","an","the","to","of","for","and","or","in","on","so","be","is","are","can","cannot","not","by","with","from","above","below","into","this","that","it","should","must","allow","allowed","prevent","add","modify","change","make","ensure","when","if","only","get","set","java","class","interface","method","file","test","tests");
    public CandidateResult match(String description,List<EntityRef> entities) {
        Set<String> requestTokens=tokens(description); List<Candidate> matches=new ArrayList<>();
        for(EntityRef entity:entities) {
            String simple=simpleName(entity);
            boolean exact=containsName(description,entity.name()) || containsName(description,simple);
            if(entity.kind().equals("FILE") && simple.endsWith(".java")) exact|=containsName(description,simple.substring(0,simple.length()-5));
            Set<String> words=tokens(entity.kind().equals("METHOD")?simple:entity.kind().equals("FILE")?simple.replaceFirst("\\.[^.]+$",""):simple);
            List<String> overlap=words.stream().filter(requestTokens::contains).sorted().toList();
            if(!exact && overlap.isEmpty()) continue;
            String kind=exact?"EXACT":overlap.size()>=2 && overlap.size()/(double)Math.max(1,words.size())>=0.66?"PROBABLE":"KEYWORD";
            String reason=exact?"Identifier mentioned explicitly (case-insensitive). This is a possible target, not proof of impact.":
                "Shared identifier tokens: "+String.join(", ",overlap)+". Requires developer review.";
            matches.add(new Candidate(entity,kind,overlap,reason));
        }
        matches.sort(Comparator.comparingInt((Candidate c) -> rank(c.matchKind())).thenComparing(c -> -c.matchedTokens().size())
                .thenComparing(c -> c.entity().name()).thenComparing(c -> c.entity().filePath()));
        return new CandidateResult(matches.stream().limit(100).toList(),matches.size()>100);
    }
    private static int rank(String kind) { return kind.equals("EXACT")?0:kind.equals("PROBABLE")?1:2; }
    public static String simpleName(EntityRef e) {
        if(e.kind().equals("METHOD")) return e.name().substring(e.name().lastIndexOf('#')+1).split("\\(")[0];
        if(e.kind().equals("FILE")) return e.name();
        return e.name().substring(e.name().lastIndexOf('.')+1);
    }
    private static boolean containsName(String text,String name) {
        return Pattern.compile("(?<![\\p{L}\\p{N}_$])"+Pattern.quote(name)+"(?![\\p{L}\\p{N}_$])",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(text).find();
    }
    static Set<String> tokens(String text) {
        String split=text.replaceAll("([a-z0-9])([A-Z])","$1 $2").replaceAll("([A-Z])([A-Z][a-z])","$1 $2");
        Set<String> result=new TreeSet<>();
        for(String word:split.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if(word.length()<3 || STOP.contains(word)) continue;
            if(Set.of("updated","updates","updating").contains(word)) word="update";
            else if(word.endsWith("ies") && word.length()>4) word=word.substring(0,word.length()-3)+"y";
            else if(word.endsWith("s") && !word.endsWith("ss") && word.length()>3) word=word.substring(0,word.length()-1);
            result.add(word);
        }
        return result;
    }
}
