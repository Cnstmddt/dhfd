package com.example.draft.meta;

import com.example.draft.meta.MetaDto.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/meta")
public class MetaController {

    static final List<String> RANKS = List.of(
            "HERALD_CRUSADER", "ARCHON_LEGEND", "ANCIENT_DIVINE");

    private final MetaAnalysisService service;
    private final MetaDataSource meta;
    private final MetaImporter importer;

    public MetaController(MetaAnalysisService service, MetaDataSource meta, MetaImporter importer) {
        this.service = service;
        this.meta = meta;
        this.importer = importer;
    }

    @GetMapping("/patches")
    public Map<String, Object> patches() {
        return Map.of("patches", meta.patches(), "ranks", RANKS, "latest", meta.latestPatch());
    }

    @GetMapping("/tierlist")
    public MetaTierList tierList(@RequestParam(required = false) String rank,
                                 @RequestParam(required = false) Integer position) {
        checkRank(rank);
        checkPosition(position);
        return service.tierList(rank, position);
    }

    @PostMapping("/pool")
    public PoolReport pool(@RequestBody PoolRequest req) {
        checkRank(req.rankTier());
        checkPosition(req.position());
        return service.pool(req);
    }

    @PostMapping("/refresh")
    public Map<String, Object> refresh() {
        return importer.syncMeta();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", e.getMessage());
    }

    static void checkRank(String rank) {
        if (rank != null && !rank.isBlank() && !RANKS.contains(rank))
            throw new IllegalArgumentException("Неизвестный ранг: " + rank + ". Допустимо: " + RANKS);
    }

    static void checkPosition(Integer position) {
        if (position != null && (position < 1 || position > 5))
            throw new IllegalArgumentException("Позиция должна быть от 1 до 5");
    }
}
