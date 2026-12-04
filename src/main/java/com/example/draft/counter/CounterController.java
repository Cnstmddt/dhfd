package com.example.draft.counter;

import com.example.draft.counter.CounterDataSource.HeroInfo;
import com.example.draft.counter.CounterDto.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api")
public class CounterController {

    private final CounterAnalysisService service;
    private final CounterDataSource data;
    private final OpenDotaDataImporter importer;

    public CounterController(CounterAnalysisService service, CounterDataSource data,
                             OpenDotaDataImporter importer) {
        this.service = service;
        this.data = data;
        this.importer = importer;
    }

    /** Ручное обновление данных из OpenDota. */
    @PostMapping("/admin/opendota/sync")
    public Map<String, Object> syncOpenDota() throws Exception {
        return importer.sync();
    }

    /** Рейтинг ответов на вражеских героев. */
    @PostMapping("/counters/analyze")
    public AnalyzeResponse analyze(@RequestBody AnalyzeRequest request) {
        return service.analyze(request);
    }

    /** Справочник: поиск по названию и фильтр по роли. */
    @GetMapping("/heroes")
    public List<HeroInfo> heroes(@RequestParam(defaultValue = "") String q,
                                 @RequestParam(required = false) String role) {
        return data.heroes(q, role);
    }

    /** Карточка героя: лучшие контры и слабые матчапы. */
    @GetMapping("/heroes/{id}/card")
    public HeroCard card(@PathVariable int id) {
        return service.card(id);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> notFound(NoSuchElementException e) {
        return Map.of("error", e.getMessage());
    }
}
