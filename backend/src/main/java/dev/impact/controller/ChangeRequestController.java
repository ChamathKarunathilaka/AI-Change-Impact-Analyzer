package dev.impact.controller;

import dev.impact.dto.ChangeDtos.*;
import dev.impact.dto.GitDtos.ImpactEvidence;
import dev.impact.dto.RepositoryDtos.PageResult;
import dev.impact.service.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/repositories/{repositoryId}/changes")
public class ChangeRequestController {
    private final ChangeRequestService changes;
    private final ImpactAnalysisService impacts;
    public ChangeRequestController(ChangeRequestService changes,ImpactAnalysisService impacts) { this.changes=changes; this.impacts=impacts; }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public Change create(@PathVariable UUID repositoryId,@Valid @RequestBody CreateChange body) { return changes.create(repositoryId,body.description()); }
    @GetMapping public PageResult<Change> list(@PathVariable UUID repositoryId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return changes.list(repositoryId,page,size); }
    @GetMapping("/{changeId}") public Change get(@PathVariable UUID repositoryId,@PathVariable UUID changeId) { return changes.get(repositoryId,changeId); }
    @PostMapping("/{changeId}/impact") public Impact run(@PathVariable UUID repositoryId,@PathVariable UUID changeId,@Valid @RequestBody(required=false) RunImpact body) { return impacts.run(repositoryId,changeId,body==null?null:body.maxDepth()); }
    @GetMapping("/{changeId}/impact") public Impact impact(@PathVariable UUID repositoryId,@PathVariable UUID changeId) { return impacts.get(repositoryId,changeId); }
    @GetMapping("/{changeId}/impact/git") public ImpactEvidence gitEvidence(@PathVariable UUID repositoryId,@PathVariable UUID changeId) { return impacts.gitEvidence(repositoryId,changeId); }
}
