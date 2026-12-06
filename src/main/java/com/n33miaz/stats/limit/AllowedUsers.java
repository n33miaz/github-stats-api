package com.n33miaz.stats.limit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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

    /** Request parameters that name the user a card is for. */
    public static final List<String> USER_PARAMS = List.of("username", "user", "login");

    private static final Logger LOG = Logger.getLogger(AllowedUsers.class.getName());

    private final List<String> users;

    public AllowedUsers(
            @Value("${stats.allowed-users:" + DEFAULT_USER + "}") String allowedUsers,
            @Value("${stats.owner:}") String owner,
            @Value("${stats.limits.max-users:" + DEFAULT_MAX_USERS + "}") int maxUsers) {
        Set<String> ordered = new LinkedHashSet<>();
        String configuredOwner = normalize(owner);
        if (!configuredOwner.isEmpty()) {
            ordered.add(configuredOwner);
        }
        Arrays.stream(allowedUsers.split(","))
                .map(AllowedUsers::normalize)
                .filter(user -> !user.isEmpty())
                .forEach(ordered::add);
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

    public String owner() {
        return users.get(0);
    }

    public boolean isAllowed(String user) {
        return user != null && users.contains(user.toLowerCase(Locale.ROOT));
    }

    public boolean isOwner(String user) {
        return user != null && owner().equals(user.toLowerCase(Locale.ROOT));
    }

    private static String normalize(String user) {
        return user == null ? "" : user.strip().toLowerCase(Locale.ROOT);
    }
}
