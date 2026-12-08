package com.example.draft.trainer;

import com.example.draft.trainer.DraftTrainer.OptionsResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/my-trainer")
public class TrainerController {

    private final AuthService auth;
    private final ProfileService profiles;
    private final TrainerData data;

    private final Map<String, DraftScenario> activeScenarios = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<String, OptionsResult> activeOptions = Collections.synchronizedMap(new LinkedHashMap<>());

    record Credentials(String login, String password) {}

    public TrainerController(AuthService auth, ProfileService profiles, TrainerData data) {
        this.auth = auth;
        this.profiles = profiles;
        this.data = data;
    }

    @PostMapping("/auth/register")
    public AuthService.AuthResult register(@RequestBody Credentials body) {
        return auth.register(body.login(), body.password());
    }

    @PostMapping("/auth/login")
    public AuthService.AuthResult login(@RequestBody Credentials body) {
        return auth.login(body.login(), body.password());
    }

    @GetMapping("/profile/{login}")
    public Map<String, Object> profile(@PathVariable String login) {
        return profiles.profile(login);
    }

    @PostMapping("/profile/{login}/recalibrate")
    public Map<String, Object> recalibrate(@PathVariable String login) {
        profiles.recalibrate(login);
        return Map.of("ok", true);
    }

    @PostMapping("/profile/{login}/reset")
    public Map<String, Object> reset(@PathVariable String login) {
        profiles.reset(login);
        return Map.of("ok", true);
    }

    @PostMapping("/draft/start")
    public Map<String, Object> start(@RequestParam String mode, @RequestParam String login) {
        int userId = auth.requireId(login);
        DraftTrainer trainer = data.trainer();

        DraftScenario scenario = "BAN".equalsIgnoreCase(mode)
                ? trainer.generateBanScenario()
                : trainer.generatePickScenario();

        OptionsResult options = trainer.generateFourOptions(scenario);

        String key = scenarioKey(userId);
        activeScenarios.put(key, scenario);
        activeOptions.put(key, options);

        List<Map<String, Object>> optionList = new ArrayList<>();
        for (HeroEvaluation ev : options.getOptionsForUser()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("heroId", ev.getHero().getId());
            o.put("name", ev.getHero().getName());
            o.put("attribute", ev.getHero().getAttribute());
            o.put("positions", ev.getHero().getPositions());
            optionList.add(o);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scenario", scenarioMap(scenario));
        out.put("options", optionList);
        return out;
    }

    @PostMapping("/draft/submit")
    public Map<String, Object> submit(@RequestBody Map<String, Object> body) {
        String login = String.valueOf(body.get("login"));
        int userId = auth.requireId(login);
        String key = scenarioKey(userId);

        DraftScenario scenario = Optional.ofNullable(activeScenarios.get(key))
                .orElseThrow(() -> new IllegalStateException("Нет активного драфта, начните заново"));
        OptionsResult options = activeOptions.get(key);
        if (options == null) throw new IllegalStateException("Нет активного драфта, начните заново");

        int heroId = ((Number) body.get("heroId")).intValue();

        Map<Integer, Integer> rankByHero = new HashMap<>();
        List<HeroEvaluation> sorted = new ArrayList<>(options.getOptionsForUser());
        sorted.sort(Comparator.comparingDouble(HeroEvaluation::getTotalScore).reversed());
        for (int i = 0; i < sorted.size(); i++) rankByHero.put(sorted.get(i).getHero().getId(), i + 1);

        Integer userRank = rankByHero.get(heroId);
        if (userRank == null) throw new IllegalArgumentException("Герой не входит в предложенные варианты");

        ProfileService.RoundOutcome outcome = profiles.recordDraftResult(
                userId, userRank, scenarioMap(scenario), heroName(options, heroId));

        List<Map<String, Object>> evaluations = sorted.stream().map(ev -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("heroId", ev.getHero().getId());
            m.put("name", ev.getHero().getName());
            m.put("totalScore", ev.getTotalScore());
            m.put("counterScore", ev.getCounterScore());
            m.put("matchupScore", ev.getMatchupScore());
            m.put("patchScore", ev.getPatchScore());
            return m;
        }).toList();

        activeScenarios.remove(key);
        activeOptions.remove(key);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("userRank", userRank);
        out.put("grade", outcome.grade());
        out.put("earnedPoints", outcome.earnedPoints());
        out.put("bestHeroId", options.getBestEvaluation().getHero().getId());
        out.put("sortedEvaluations", evaluations);
        return out;
    }

    private static String heroName(OptionsResult options, int heroId) {
        return options.getOptionsForUser().stream()
                .filter(ev -> ev.getHero().getId() == heroId)
                .map(ev -> ev.getHero().getName())
                .findFirst().orElse("?");
    }

    private static String scenarioKey(int userId) {
        return "u" + userId;
    }

    private static Map<String, Object> scenarioMap(DraftScenario scenario) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mode", scenario.getMode());
        m.put("targetPosition", scenario.getTargetPosition());
        m.put("enemyTeam", teamMap(scenario.getEnemyTeam()));
        m.put("allyTeam", teamMap(scenario.getAllyTeam()));
        return m;
    }

    private static List<Map<String, Object>> teamMap(List<DraftScenario.TeamSlot> slots) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DraftScenario.TeamSlot slot : slots) {
            Map<String, Object> hero = new LinkedHashMap<>();
            hero.put("id", slot.getHero().getId());
            hero.put("name", slot.getHero().getName());
            hero.put("attribute", slot.getHero().getAttribute());
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("position", slot.getPosition());
            s.put("hero", hero);
            out.add(s);
        }
        return out;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> notFound(NotFoundException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> conflict(IllegalStateException e) {
        return Map.of("error", e.getMessage());
    }
}
