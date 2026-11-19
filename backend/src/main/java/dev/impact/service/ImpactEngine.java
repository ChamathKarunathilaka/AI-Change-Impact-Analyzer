package dev.impact.service;

import dev.impact.dto.AnalysisDtos.RelationshipInfo;
import dev.impact.dto.ChangeDtos.*;
import org.springframework.stereotype.Component;
import java.util.*;

/** Deterministic bounded traversal. Categories describe review scope, not breakage probabilities. */
@Component
public class ImpactEngine {
    public static final String VERSION="graph-impact-v1";
    private record Hop(UUID typeId,int depth,boolean weak,List<String> path,List<Evidence> evidence) {}
    public ImpactResult analyze(ChangeStructure.Structure structure,CandidateResult candidates,int maxDepth,int maxResults) {
        Map<UUID,EntityRef> types=new LinkedHashMap<>();
        Map<UUID,List<EntityRef>> byFile=new HashMap<>();
        Map<UUID,List<EntityRef>> methods=new HashMap<>();
        for(EntityRef e:structure.entities()) {
            if(e.kind().equals("METHOD")) methods.computeIfAbsent(e.classId(),k -> new ArrayList<>()).add(e);
            else if(!e.kind().equals("FILE")) { types.put(e.id(),e); byFile.computeIfAbsent(e.fileId(),k -> new ArrayList<>()).add(e); }
        }
        Map<UUID,List<RelationshipInfo>> incoming=new HashMap<>(),outgoing=new HashMap<>();
        structure.relationships().stream().filter(r -> r.targetId()!=null && "INTERNAL".equals(r.resolution()))
            .sorted(Comparator.comparing(RelationshipInfo::sourceName).thenComparing(RelationshipInfo::targetName).thenComparing(RelationshipInfo::kind).thenComparingInt(RelationshipInfo::lineNumber))
            .forEach(r -> { incoming.computeIfAbsent(r.targetId(),k -> new ArrayList<>()).add(r); outgoing.computeIfAbsent(r.sourceId(),k -> new ArrayList<>()).add(r); });
        LinkedHashMap<UUID,ImpactItem> found=new LinkedHashMap<>(); List<String> warnings=new ArrayList<>();
        warnings.add("All results are potential review scope, not confirmed behavior changes. DIRECT means an explicit name match, not a verified change target.");
        warnings.add("Method targets traverse their declaring class. Caller methods are located by saved call-site line ranges; method-to-method dependencies are not inferred.");
        if(structure.unresolved()>0) warnings.add(structure.unresolved()+" unresolved/ambiguous structural references are excluded from traversal.");
        if(!"COMPLETE".equals(structure.status())) warnings.add("Structure analysis is partial; missing edges can hide relevant dependents.");
        if(candidates.candidates().isEmpty()) return new ImpactResult("NO_CANDIDATES",maxDepth,List.of(),List.of("No matching entities. Use an exact class, method or filename in a new request."),false,VERSION,null);
        boolean exact=candidates.candidates().stream().anyMatch(c -> c.matchKind().equals("EXACT"));
        String tier=exact?"EXACT":candidates.candidates().stream().anyMatch(c -> c.matchKind().equals("PROBABLE"))?"PROBABLE":"KEYWORD";
        List<Candidate> seeds=candidates.candidates().stream().filter(c -> c.matchKind().equals(tier)).limit(20).toList();
        boolean limited=candidates.truncated() || candidates.candidates().stream().filter(c -> c.matchKind().equals(tier)).count()>20;
        if(!exact) warnings.add("No explicit target was identified. Traversal from the strongest name candidates is classified RELATED, not DIRECT or INDIRECT.");
        Map<UUID,Boolean> roots=new LinkedHashMap<>();
        for(Candidate c:seeds) {
            EntityRef e=c.entity();
            add(found,e,exact?"DIRECT":"RELATED",0,"Possible starting point: "+c.reason(),List.of(e.name()),List.of(matchEvidence(c)));
            List<EntityRef> owners=e.kind().equals("FILE")?byFile.getOrDefault(e.fileId(),List.of()):e.kind().equals("METHOD")?List.of(types.get(e.classId())):List.of(e);
            for(EntityRef owner:owners) if(owner!=null) {
                roots.put(owner.id(),!exact);
                if(!owner.id().equals(e.id())) add(found,owner,e.kind().equals("METHOD")?"RELATED":exact?"DIRECT":"RELATED",0,
                    "Declaring type of the candidate; traversal is at class granularity.",List.of(e.name(),owner.name()),List.of(matchEvidence(c),
                    new Evidence("CONTAINMENT",null,e.name(),owner.name(),"DECLARED_IN",e.fileId(),e.startLine(),"Saved declaration ownership.")));
            }
        }
        if(found.size()>maxResults) limited=true;
        for(boolean reverse:List.of(true,false)) {
            ArrayDeque<Hop> queue=new ArrayDeque<>(); Map<String,Integer> seen=new HashMap<>();
            roots.forEach((id,weak) -> queue.add(new Hop(id,0,weak || !reverse,List.of(types.get(id).name()),List.of())));
            while(!queue.isEmpty()) {
                Hop h=queue.remove(); String key=h.typeId()+":"+h.weak();
                if(seen.getOrDefault(key,Integer.MAX_VALUE)<=h.depth()) continue;
                seen.put(key,h.depth());
                if(h.depth()>=maxDepth) continue;
                for(RelationshipInfo r:(reverse?incoming:outgoing).getOrDefault(h.typeId(),List.of())) {
                    UUID nextId=reverse?r.sourceId():r.targetId(); EntityRef next=types.get(nextId);
                    if(next==null || nextId.equals(h.typeId())) continue;
                    boolean weak=h.weak() || r.kind().equals("IMPORT");
                    List<String> path=new ArrayList<>(h.path()); if(reverse) path.addFirst(next.name()); else path.add(next.name());
                    List<Evidence> evidence=new ArrayList<>(h.evidence());
                    Evidence edge=new Evidence("STRUCTURE",r.id(),r.sourceName(),r.targetName(),r.kind(),r.sourceFileId(),r.lineNumber(),r.evidence());
                    if(reverse) evidence.addFirst(edge); else evidence.add(edge);
                    if(found.size()>=maxResults && !found.containsKey(next.id())) { limited=true; continue; }
                    add(found,next,isTest(next)?"TEST":weak?"RELATED":"INDIRECT",h.depth()+1,
                        reverse?(weak?"Connected through a weak or unconfirmed starting point.":"Depends on the target through saved internal relationships."):
                        "Outgoing dependency of a starting point; contextual review, not evidence that this dependency will change.",path,evidence);
                    if(reverse && r.kind().equals("CALL")) {
                        for(EntityRef method:methods.getOrDefault(nextId,List.of())) if(method.startLine()<=r.lineNumber() && method.endLine()>=r.lineNumber()) {
                            if(found.size()>=maxResults && !found.containsKey(method.id())) { limited=true; break; }
                            List<String> methodPath=new ArrayList<>(path); methodPath.set(0,method.name());
                            add(found,method,isTest(method)?"TEST":weak?"RELATED":"INDIRECT",h.depth()+1,
                                "Saved call site lies inside this method and calls the connected type. This does not establish a specific target-method dependency.",methodPath,evidence);
                        }
                    }
                    queue.add(new Hop(nextId,h.depth()+1,weak,List.copyOf(path),List.copyOf(evidence)));
                }
            }
        }
        // Name-only candidates remain visible, but weaker matches do not become additional traversal roots.
        for(Candidate c:candidates.candidates()) {
            if(found.size()>=maxResults && !found.containsKey(c.entity().id())) { limited=true; continue; }
            add(found,c.entity(),isTest(c.entity())?"TEST":"RELATED",0,c.reason(),List.of(c.entity().name()),List.of(matchEvidence(c)));
        }
        List<ImpactItem> affected=new ArrayList<>(found.values());
        if(maxDepth>0) for(EntityRef test:structure.entities()) {
            if(test.kind().equals("FILE") || test.kind().equals("METHOD") || !isTest(test)) continue;
            String base=CandidateMatcher.simpleName(test).replaceFirst("(?i)(Tests?|IT)$","");
            for(ImpactItem item:affected) {
                if(isTest(item.entity()) || item.entity().kind().equals("FILE") || item.entity().kind().equals("METHOD") || item.depth()>=maxDepth) continue;
                if(!base.equalsIgnoreCase(CandidateMatcher.simpleName(item.entity()))) continue;
                if(found.size()>=maxResults && !found.containsKey(test.id())) { limited=true; break; }
                add(found,test,"TEST",item.depth()+1,"Test naming convention matches "+item.entity().name()+"; execution coverage is unverified.",List.of(test.name(),item.entity().name()),
                    List.of(new Evidence("NAMING",null,test.name(),item.entity().name(),"TEST_NAME",test.fileId(),test.startLine(),"Test/Tests/IT suffix matches the class name; not a dependency edge.")));
            }
        }
        if(limited) warnings.add("Candidate, traversal-root or result limit reached; this result is truncated.");
        List<ImpactItem> result=found.values().stream().sorted(Comparator.comparingInt((ImpactItem i) -> priority(i.level())).thenComparingInt(ImpactItem::depth).thenComparing(i -> i.entity().name())).limit(maxResults).toList();
        return new ImpactResult("SUCCESS",maxDepth,result,List.copyOf(warnings),limited,VERSION,null);
    }
    private static Evidence matchEvidence(Candidate c) { return new Evidence("NAME_MATCH",null,c.entity().name(),c.entity().name(),c.matchKind(),c.entity().fileId(),c.entity().startLine(),c.reason()); }
    private static void add(Map<UUID,ImpactItem> found,EntityRef entity,String level,int depth,String reason,List<String> path,List<Evidence> evidence) {
        ImpactItem previous=found.get(entity.id());
        if(previous==null || priority(level)<priority(previous.level()) || priority(level)==priority(previous.level()) && depth<previous.depth())
            found.put(entity.id(),new ImpactItem("entity-"+entity.id(),entity,level,depth,reason,List.copyOf(path),List.copyOf(evidence),null));
    }
    private static int priority(String level) { return switch(level) { case "DIRECT" -> 0; case "TEST" -> 1; case "INDIRECT" -> 2; default -> 3; }; }
    private static boolean isTest(EntityRef e) { return e.filePath().matches("(?i).*(/test/|/tests/).*" ) || CandidateMatcher.simpleName(e).matches(".*(Tests?|IT)$"); }
}
