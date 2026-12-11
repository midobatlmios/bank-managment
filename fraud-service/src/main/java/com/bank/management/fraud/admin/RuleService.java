package com.bank.management.fraud.admin;

import com.bank.management.common.core.error.ConflictException;
import com.bank.management.common.core.error.DuplicateException;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.fraud.admin.RuleRepository.StoredRule;
import com.bank.management.fraud.admin.RuleViews.CreateRuleRequest;
import com.bank.management.fraud.admin.RuleViews.RuleView;
import com.bank.management.fraud.admin.RuleViews.UpdateRuleRequest;
import com.bank.management.fraud.rule.FraudRuleCache;
import com.bank.management.fraud.rule.FraudRules;
import com.bank.management.fraud.rule.RuleType;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Admins manage the fraud rules (DESIGN §9, task 5.6).
 *
 * <p><b>Every change empties the rule cache</b>, so the very next pre-check uses it instead of the
 * copy kept for 60 s.
 *
 * <p><b>Why no {@code @Transactional} here, on purpose:</b> each change is one SQL statement, which
 * commits on its own. So when {@link FraudRuleCache#evict()} runs, the change is already in the
 * database. Inside a transaction, the cache would be emptied <i>before</i> the commit, and a pre-check
 * in between could load the old row again and keep it for a minute.
 *
 * <p><b>Why check parameters with {@link FraudRules}:</b> it is the code that turns rows into rules
 * for the pre-check. Checking with it means the API refuses exactly what the engine couldn't run.
 */
@Service
public class RuleService {
    private static final Logger log = LoggerFactory.getLogger(RuleService.class);

    private final RuleRepository rules;
    private final FraudRules fraudRules;
    private final FraudRuleCache cache;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RuleService(RuleRepository rules, FraudRules fraudRules, FraudRuleCache cache, ObjectMapper objectMapper,
            Clock clock) {
        this.rules = rules;
        this.fraudRules = fraudRules;
        this.cache = cache;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public List<RuleView> list() {
        return rules.findAll().stream().map(this::view).toList();
    }

    public RuleView get(long id) {
        return view(find(id));
    }

    public RuleView create(CreateRuleRequest request, long adminId) {
        String code = request.code();
        String parameters = objectMapper.writeValueAsString(request.parameters());
        // 400 with the field (e.g. parameters.minAmount) if the engine couldn't run it.
        fraudRules.create(code, request.type().name(), request.weight(), parameters);
        boolean enabled = request.enabled() == null || request.enabled();
        try {
            rules.insert(code, request.name().strip(), request.type().name(), parameters, request.weight(), enabled,
                    clock.instant());
        } catch (DuplicateKeyException exception) {
            // The unique key decides, not a SELECT before the INSERT: two admins creating the same code
            // at the same moment would both pass a SELECT.
            throw new DuplicateException("code", "A fraud rule with code " + code + " already exists");
        }
        cache.evict();
        log.info("Fraud rule {} created by admin {}: weight {}, parameters {}, enabled {}",
                code, adminId, request.weight(), parameters, enabled);
        return view(rules.findByCode(code).orElseThrow());
    }

    public RuleView update(long id, UpdateRuleRequest request, long adminId) {
        StoredRule current = find(id);
        String parameters = objectMapper.writeValueAsString(request.parameters());
        fraudRules.create(current.code(), current.type(), request.weight(), parameters);
        if (!rules.update(id, request.version(), request.name().strip(), parameters, request.weight(),
                clock.instant())) {
            throw new ConflictException("Fraud rule " + current.code() + " was changed by someone else since version "
                    + request.version() + ": read it again and redo your change");
        }
        cache.evict();
        log.info("Fraud rule {} changed by admin {}: weight {} -> {}, parameters {} -> {}",
                current.code(), adminId, current.weight(), request.weight(), current.parameters(), parameters);
        return get(id);
    }

    /**
     * Turns a rule on or off; asking for the state it already has changes nothing. Before turning it
     * on, its stored parameters are checked: a row edited by hand in SQL may be broken, and the
     * pre-check would only skip it with an error in the log.
     */
    public RuleView setEnabled(long id, boolean enabled, long adminId) {
        StoredRule current = find(id);
        if (enabled) {
            fraudRules.create(current.code(), current.type(), current.weight(), current.parameters());
        }
        if (rules.setEnabled(id, enabled, clock.instant())) {
            cache.evict();
            log.info("Fraud rule {} {} by admin {}", current.code(), enabled ? "enabled" : "disabled", adminId);
        }
        return get(id);
    }

    private StoredRule find(long id) {
        return rules.find(id).orElseThrow(() -> new NotFoundException("Fraud rule " + id + " not found"));
    }

    private RuleView view(StoredRule rule) {
        JsonNode parameters = objectMapper.readTree(rule.parameters());
        return new RuleView(rule.id(), rule.code(), rule.name(), RuleType.valueOf(rule.type()), parameters,
                rule.weight(), rule.enabled(), rule.version(), rule.createdAt(), rule.updatedAt());
    }
}
