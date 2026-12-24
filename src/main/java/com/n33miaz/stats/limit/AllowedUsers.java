package com.n33miaz.stats.limit;

import jakarta.servlet.ServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.logging.Logger;

/**
 * Users the API serves, in configuration order. The owner comes first: {@code stats.owner}
 * when set, otherwise the first user of {@code stats.allowed-users}. The list is cut to
 * {@code stats.limits.max-users} entries, owner included.
 */
@Component
public class AllowedUsers {

    public static final String DEFAULT_USER = "n33miaz";
    public static final int DEFAULT_MAX_USERS = 10;

    private static final String WAKA_PARAM = "waka_user";

    /** Request parameters that name the user a card is for. */
    public static final List<String> USER_PARAMS = List.of("username", "user", "login", WAKA_PARAM);

    /**
     * Suffix of the second name MVC binds to a request parameter: {@code @RequestParam} reads
     * {@code name[]} when {@code name} is absent.
     */
    static final String ARRAY_SUFFIX = "[]";

    /** WakaTime alias for the owner of the API key, never accepted from a caller. */
    private static final String RESERVED_USER = "current";

    private static final Logger LOG = Logger.getLogger(AllowedUsers.class.getName());

    private final List<String> users;
    private final String wakaOwner;

    public AllowedUsers(String allowedUsers, String owner, int maxUsers) {
        this(allowedUsers, owner, maxUsers, DEFAULT_USER);
    }

    @Autowired
    public AllowedUsers(
            @Value("${stats.allowed-users:" + DEFAULT_USER + "}") String allowedUsers,
            @Value("${stats.owner:}") String owner,
            @Value("${stats.limits.max-users:" + DEFAULT_MAX_USERS + "}") int maxUsers,
            @Value("${wakatime.key-owner:" + DEFAULT_USER + "}") String wakaOwner) {
        this.wakaOwner = normalize(wakaOwner);
        Set<String> ordered = new LinkedHashSet<>();
        String configuredOwner = normalize(owner);
        if (!configuredOwner.isEmpty() && !configuredOwner.equals(RESERVED_USER)) {
            ordered.add(configuredOwner);
        }
        ordered.addAll(names(allowedUsers));
        if (ordered.isEmpty()) {
            ordered.add(DEFAULT_USER);
        }
        List<String> list = new ArrayList<>(ordered);
        int limit = Math.max(1, maxUsers);
        if (list.size() > limit) {
            LOG.warning("stats.allowed-users lists " + list.size() + " users; only the first " + limit
                    + " are served (stats.limits.max-users)");
            list = list.subList(0, limit);
        }
        this.users = List.copyOf(list);
    }

    /** Lower-cased names of a comma-separated list, in order. */
    private static Set<String> names(String allowedUsers) {
        return Arrays.stream(allowedUsers.split(","))
                .map(AllowedUsers::normalize)
                .filter(user -> !user.isEmpty() && !user.equals(RESERVED_USER))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** The users served, lower-cased, owner first. */
    public List<String> served() {
        return users;
    }

    public String owner() {
        return users.get(0);
    }

    /**
     * The owner's login at {@code provider}. WakaTime uses {@code wakatime.key-owner} when that user
     * is served; a key owner that is not served can never be requested, so {@link #owner()} applies.
     */
    public String owner(UpstreamBudget.Provider provider) {
        return provider == UpstreamBudget.Provider.WAKATIME && users.contains(wakaOwner) ? wakaOwner : owner();
    }

    public boolean isAllowed(String user) {
        return user != null && users.contains(fold(user));
    }

    /** True when {@code value} of the user parameter {@code param} names the owner. */
    public boolean isOwner(String param, String value) {
        if (value == null) {
            return false;
        }
        String name = fold(value);
        return owner().equals(name) || WAKA_PARAM.equals(param) && wakaOwner.equals(name);
    }

    /**
     * Every value a controller may receive for the user parameter {@code param}, under each name
     * MVC binds to it. Access checks must read user names only through this method.
     */
    public static List<String> requestValues(ServletRequest request, String param) {
        List<String> values = new ArrayList<>();
        for (String name : List.of(param, param + ARRAY_SUFFIX)) {
            String[] found = request.getParameterValues(name);
            if (found != null) {
                values.addAll(Arrays.asList(found));
            }
        }
        return values;
    }

    /**
     * Lower-cases ASCII letters only. Full Unicode lower-casing would map look-alikes such as the
     * Kelvin sign to ASCII names that the upstream APIs treat as other users.
     */
    public static String fold(String user) {
        StringBuilder folded = null;
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                if (folded == null) {
                    folded = new StringBuilder(user);
                }
                folded.setCharAt(i, (char) (c + ('a' - 'A')));
            }
        }
        return folded == null ? user : folded.toString();
    }

    private static String normalize(String user) {
        return user == null ? "" : fold(user.strip());
    }
}
