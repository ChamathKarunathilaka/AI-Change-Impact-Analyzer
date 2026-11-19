package dev.impact.service;

import dev.impact.dto.AnalysisDtos.RelationshipInfo;
import dev.impact.dto.ChangeDtos.EntityRef;
import dev.impact.exception.ApiException;
import dev.impact.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;

/** Repository-scoped read model shared by candidate matching and deterministic traversal. */
@Service
public class ChangeStructure {
    private final CodeFileRepository files;
    private final CodeTypeRepository types;
    private final CodeMethodRepository methods;
    private final RelationshipRepository relationships;
    private final AnalysisSnapshotRepository snapshots;
    public ChangeStructure(CodeFileRepository files,CodeTypeRepository types,CodeMethodRepository methods,
                           RelationshipRepository relationships,AnalysisSnapshotRepository snapshots) {
        this.files=files; this.types=types; this.methods=methods; this.relationships=relationships; this.snapshots=snapshots;
    }
    public record Structure(Instant analyzedAt,String status,int unresolved,List<EntityRef> entities,List<RelationshipInfo> relationships) {}
    @Transactional(readOnly=true)
    public Structure load(UUID repo) {
        var snapshot=snapshots.findById(repo).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,"Run Java structure analysis before creating a change request."));
        Map<UUID,String> paths=new HashMap<>(); List<EntityRef> entities=new ArrayList<>();
        files.findByRepositoryIdOrderByRelativePath(repo).forEach(f -> {
            paths.put(f.id,f.relativePath);
            entities.add(new EntityRef(f.id,"FILE",f.fileName,f.id,f.relativePath,null,1,Math.max(1,f.lineCount)));
        });
        types.findByRepositoryIdOrderByQualifiedName(repo).forEach(t -> entities.add(new EntityRef(t.id,t.kind,t.qualifiedName,t.file.getId(),paths.get(t.file.getId()),t.id,t.startLine,t.endLine)));
        methods.findByRepositoryIdOrderByStartLine(repo).forEach(m -> entities.add(new EntityRef(m.id,"METHOD",m.owner.getQualifiedName()+"#"+m.signature,
                m.owner.getFile().getId(),paths.get(m.owner.getFile().getId()),m.owner.getId(),m.startLine,m.endLine)));
        return new Structure(snapshot.analyzedAt,snapshot.status,snapshot.unresolvedCount,List.copyOf(entities),
                relationships.findByRepositoryIdOrderByLineNumber(repo).stream().map(RelationshipInfo::from).toList());
    }
    public boolean stale(UUID repo,Instant analyzedAt) {
        return snapshots.findById(repo).map(s -> !s.analyzedAt.equals(analyzedAt)).orElse(true);
    }
}
