package dev.impact.service;

import dev.impact.configuration.ImpactProperties;
import dev.impact.dto.ChangeDtos.*;
import dev.impact.dto.GitDtos.*;
import dev.impact.exception.ApiException;
import dev.impact.model.ImpactAnalysis;
import dev.impact.repository.*;
import org.slf4j.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@Transactional(readOnly=true)
public class ImpactAnalysisService {
    private static final Logger log=LoggerFactory.getLogger(ImpactAnalysisService.class);
    private final ProjectRepository projects;
    private final ChangeRequestService changes;
    private final ChangeStructure structure;
    private final ImpactEngine engine;
    private final ImpactAnalysisRepository impacts;
    private final ImpactProperties config;
    private final JsonSnapshots json;
    private final GitHistoryService gitHistory;
    public ImpactAnalysisService(ProjectRepository projects,ChangeRequestService changes,ChangeStructure structure,ImpactEngine engine,
                                 ImpactAnalysisRepository impacts,ImpactProperties config,JsonSnapshots json,GitHistoryService gitHistory) {
        this.projects=projects; this.changes=changes; this.structure=structure; this.engine=engine; this.impacts=impacts; this.config=config; this.json=json; this.gitHistory=gitHistory;
    }
    @Transactional
    public Impact run(UUID repo,UUID changeId,Integer requestedDepth) {
        int depth=requestedDepth==null?config.maxDepth():requestedDepth;
        if(depth<0 || depth>8) throw ApiException.badRequest("Maximum traversal depth must be between 0 and 8.");
        var project=projects.lockById(repo).orElseThrow(() -> ApiException.notFound("Repository not found."));
        var change=changes.require(repo,changeId); var data=structure.load(repo);
        var candidates=changes.refresh(change,data); var deterministic=engine.analyze(data,candidates,depth,config.maxResults());
        var result=gitHistory.enrich(project,deterministic,candidates);
        ImpactAnalysis impact=new ImpactAnalysis(); impact.changeRequest=change; impact.createdAt=ChangeRequestService.now(); impact.structureAnalyzedAt=data.analyzedAt(); impact.resultJson=json.write(result);
        impacts.save(impact); change.status=result.status().equals("NO_CANDIDATES")?"NO_CANDIDATES":"IMPACT_ANALYZED";
        log.info("Impact analysis {} for change {}: {} review items",impact.id,changeId,result.items().size());
        return view(repo,impact);
    }
    public Impact get(UUID repo,UUID changeId) { return view(repo,require(repo,changeId)); }
    public ImpactEvidence gitEvidence(UUID repo,UUID changeId) {
        Impact impact=get(repo,changeId);
        ImpactResult result=impact.result();
        Status status=result.gitStatus()==null
                ? new Status("UNAVAILABLE","This impact snapshot predates Git evidence.",null,false)
                : result.gitStatus();
        return new ImpactEvidence(impact.id(),status,result.items().stream()
                .map(i -> new ItemEvidence(i.evidenceId(),i.level(),i.entity().filePath(),i.gitEvidence()))
                .toList());
    }
    public ImpactAnalysis require(UUID repo,UUID changeId) {
        changes.require(repo,changeId);
        return impacts.findFirstByChangeRequestIdOrderByCreatedAtDesc(changeId).orElseThrow(() -> ApiException.notFound("No deterministic impact analysis yet."));
    }
    private Impact view(UUID repo,ImpactAnalysis impact) {
        return new Impact(impact.id,impact.changeRequest.getId(),impact.createdAt,impact.structureAnalyzedAt,structure.stale(repo,impact.structureAnalyzedAt),json.read(impact.resultJson,ImpactResult.class));
    }
}
