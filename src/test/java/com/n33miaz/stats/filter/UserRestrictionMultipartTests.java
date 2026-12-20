package com.n33miaz.stats.filter;

import com.n33miaz.stats.service.CacheMaintenanceService;
import com.n33miaz.stats.service.ContribService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.WakaTimeService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

// runs the real servlet container: the container and the MVC layer parse multipart bodies differently
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.config.name=integration-test")
class UserRestrictionMultipartTests {

    @MockitoBean
    private CacheMaintenanceService cacheMaintenanceService;

    @MockitoBean
    private ContribService contribService;

    @MockitoBean
    private GithubService githubService;

    @MockitoBean
    private WakaTimeService wakaTimeService;

    @LocalServerPort
    private int port;

    @ParameterizedTest
    @CsvSource({
            "multipart/mixed, /api/contrib?username=n33miaz, waka_user, current",
            "multipart/mixed, /api/contrib, username, unlisted-user",
            "multipart/mixed, /api/contrib?username=n33miaz, waka_user[], unlisted-user",
            "multipart/form-data, /api/contrib?username=n33miaz, waka_user, unlisted-user",
    })
    void userNamesInAMultipartBodyAreRestricted(String type, String path, String name, String value)
            throws Exception {
        String body = "--b\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n"
                + "--b--\r\n";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", type + "; boundary=b")
                .method("GET", HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.body()).contains("Access Restricted");
    }
}
