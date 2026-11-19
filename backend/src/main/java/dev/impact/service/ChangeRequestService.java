package dev.impact.service;

import dev.impact.dto.ChangeDtos.*;
import dev.impact.dto.RepositoryDtos.PageResult;
import dev.impact.exception.ApiException;
import dev.impact.model.*;
import dev.impact.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
@Transactional(readOnly=true)
public class ChangeRequestService {
    private final ProjectRepository projects;
    private final ChangeRequestRepository requests;
    private final ChangeStructure structure;
    private final CandidateMatcher matcher;
    private final JsonSnapshots json;
    public ChangeRequestService(ProjectRepository projects,ChangeRequestRepository requests,ChangeStructure structure,CandidateMatcher matcher,JsonSnapshots json) {
        this.projects=projects; this.requests=requests; this.structure=structure; this.matcher=matcher; this.json=json;
    }
    @Transactional
    public Change create(UUID repo,String description) {
        if(description==null || description.isBlank() || description.length()>4000) throw ApiException.badRequest("Description must contain 1 to 4000 characters.");
        var project=projects.lockById(repo).orElseThrow(() -> ApiException.notFound("Repository not found."));
        if(!"READY".equals(project.status)) throw ApiException.badRequest("Repository is not ready.");
        var data=structure.load(repo);
        ChangeRequest request=new ChangeRequest(); request.repository=project; request.description=description.trim(); request.createdAt=now();
        refresh(request,data); requests.save(request); return view(request);
    }
    public Change get(UUID repo,UUID id) { return view(require(repo,id)); }
    public PageResult<Change> list(UUID repo,int page,int size) {
        if(!projects.existsById(repo)) throw ApiException.notFound("Repository not found.");
        return PageResult.from(requests.findByRepositoryId(repo,RepositoryService.page(page,size,"createdAt").withSort(org.springframework.data.domain.Sort.by("createdAt").descending())).map(this::view));
    }
    public ChangeRequest require(UUID repo,UUID id) {
        return requests.findByIdAndRepositoryId(id,repo).orElseThrow(() -> ApiException.notFound("Change request not found in this repository."));
    }
    public CandidateResult refresh(ChangeRequest request,ChangeStructure.Structure data) {
        var matches=matcher.match(request.description,data.entities()); request.candidatesJson=json.write(matches);
        request.structureAnalyzedAt=data.analyzedAt(); request.matcherVersion=CandidateMatcher.VERSION;
        request.status=matches.candidates().isEmpty()?"NO_CANDIDATES":"CANDIDATES_IDENTIFIED";
        return matches;
    }
    private Change view(ChangeRequest request) {
        var matches=json.read(request.candidatesJson,CandidateResult.class);
        return new Change(request.id,request.repository.getId(),request.description,request.createdAt,request.status,request.structureAnalyzedAt,
            structure.stale(request.repository.getId(),request.structureAnalyzedAt),matches.candidates(),matches.truncated(),request.matcherVersion);
    }
    public static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
}
