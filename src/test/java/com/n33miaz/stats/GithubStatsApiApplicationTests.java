package com.n33miaz.stats;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.n33miaz.stats.service.CacheMaintenanceService;

@SpringBootTest(properties = "spring.config.name=integration-test")
class GithubStatsApiApplicationTests {

	@MockitoBean
	CacheMaintenanceService cacheMaintenanceService;

	@Test
	void contextLoads() {
	}

}
