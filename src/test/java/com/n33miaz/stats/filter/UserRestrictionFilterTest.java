package com.n33miaz.stats.filter;

import com.n33miaz.stats.limit.AllowedUsers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Locale;
import java.util.Map;

import static com.n33miaz.stats.filter.UserRestrictionFilter.DEFAULT_ALLOWED_USER;
import static org.assertj.core.api.Assertions.assertThat;

class UserRestrictionFilterTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(UserRestrictionFilter.class, AllowedUsers.class);

    @Test
    void defaultAcceptsOnlyTheDefaultUser() {
        runner.run(context -> {
            UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

            for (String param : new String[] { "username", "user", "login" }) {
                assertAccepted(filter, param, DEFAULT_ALLOWED_USER);
                assertAccepted(filter, param, DEFAULT_ALLOWED_USER.toUpperCase(Locale.ROOT));
                assertRejected(filter, param, "someone-else");
            }
        });
    }

    @Test
    void configuredListAcceptsItsUsersAndRejectsOthers() {
        runner.withPropertyValues("stats.allowed-users= alice, Bob ,").run(context -> {
            UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

            assertAccepted(filter, "username", "ALICE");
            assertAccepted(filter, "user", "bob");
            assertRejected(filter, "username", "carol");
            assertRejected(filter, "username", "alice,Bob");
            assertRejected(filter, "username", DEFAULT_ALLOWED_USER);
        });
    }

    @Test
    void wakaUserAcceptsOnlyAllowedUsers() {
        runner.run(context -> {
            UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

            assertAccepted(filter, "username", DEFAULT_ALLOWED_USER);
            assertAccepted(filter, "waka_user", DEFAULT_ALLOWED_USER);
            assertAccepted(filter, "waka_user", DEFAULT_ALLOWED_USER.toUpperCase(Locale.ROOT));
            assertRejected(filter, "waka_user", "current");
            assertRejected(filter, "waka_user", "CURRENT");
            assertRejected(filter, "waka_user", "someone-else");
            assertRejected(filter, "waka_user", "");
        });
    }

    @Test
    void currentIsRefusedEvenWhenListed() {
        runner.withPropertyValues("stats.allowed-users=alice,Current").run(context -> {
            UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

            assertAccepted(filter, "waka_user", "alice");
            for (String param : new String[] { "username", "user", "login", "waka_user" }) {
                assertRejected(filter, param, "current");
            }
        });
    }

    @Test
    void everyValueOfARepeatedParameterIsChecked() {
        runner.run(context -> {
            UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

            for (String param : new String[] { "username", "user", "login", "waka_user" }) {
                assertRejected(filter, param, DEFAULT_ALLOWED_USER, "current");
            }
        });
    }

    @Test
    void repeatedAllowedValuesAreRejected() {
        runner.run(context -> {
            UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

            for (String param : new String[] { "username", "user", "login", "waka_user",
                    "username[]", "user[]" }) {
                assertRejected(filter, param, DEFAULT_ALLOWED_USER, DEFAULT_ALLOWED_USER);
            }
            MockHttpServletRequest mixed = request("username", DEFAULT_ALLOWED_USER);
            mixed.addParameter("username[]", DEFAULT_ALLOWED_USER);
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(mixed, new MockHttpServletResponse(), chain);
            assertThat(chain.getRequest()).isNull();
        });
    }

    @Test
    void bracketedFormsOfTheUserParametersAreChecked() {
        runner.run(context -> {
            UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

            for (String param : new String[] { "username[]", "user[]", "login[]", "waka_user[]" }) {
                assertAccepted(filter, param, DEFAULT_ALLOWED_USER);
                assertRejected(filter, param, "someone-else");
                assertRejected(filter, param, "current");
                assertRejected(filter, param, DEFAULT_ALLOWED_USER, "someone-else");
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "  ", " , ," })
    void listWithoutUsernamesKeepsTheDefault(String configured) {
        runner.withPropertyValues("stats.allowed-users=" + configured).run(context -> {
            UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

            assertAccepted(filter, "username", DEFAULT_ALLOWED_USER);
            assertRejected(filter, "username", "someone-else");
            assertRejected(filter, "username", "");
        });
    }

    @Test
    void listCanComeFromAnEnvironmentVariable() {
        runner.withInitializer(context -> context.getEnvironment().getPropertySources().replace(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        Map.of("STATS_ALLOWED_USERS", "alice,bob"))))
                .run(context -> {
                    UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

                    assertAccepted(filter, "username", "bob");
                    assertRejected(filter, "username", "carol");
                });
    }

    @Test
    void usersBeyondTheMaximumAreRejectedAndTheOwnerIsKept() {
        runner.withPropertyValues("stats.allowed-users=alice,bob,carol", "stats.owner=dave",
                "stats.limits.max-users=2").run(context -> {
                    UserRestrictionFilter filter = context.getBean(UserRestrictionFilter.class);

                    assertThat(context.getBean(AllowedUsers.class).owner()).isEqualTo("dave");
                    assertAccepted(filter, "username", "dave");
                    assertAccepted(filter, "username", "alice");
                    assertRejected(filter, "username", "bob");
                    assertRejected(filter, "username", "carol");
                });
    }

    @Test
    void ownerDefaultsToTheFirstAllowedUser() {
        runner.withPropertyValues("stats.allowed-users=Carol,alice").run(context ->
                assertThat(context.getBean(AllowedUsers.class).owner()).isEqualTo("carol"));
    }

    private static void assertAccepted(UserRestrictionFilter filter, String param, String value) throws Exception {
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request(param, value), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).as("%s=%s", param, value).isNotNull();
    }

    private static void assertRejected(UserRestrictionFilter filter, String param, String... values) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request(param, values), response, chain);

        assertThat(chain.getRequest()).as("%s=%s", param, String.join("&", values)).isNull();
        assertThat(response.getContentType()).startsWith("image/svg+xml");
    }

    private static MockHttpServletRequest request(String param, String... values) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/stats");
        request.addParameter(param, values);
        return request;
    }
}
