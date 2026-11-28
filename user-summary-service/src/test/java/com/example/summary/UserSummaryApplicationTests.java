package com.example.summary;

import com.example.summary.api.model.PostItem;
import com.example.summary.api.model.PostsStatus;
import com.example.summary.api.model.UserSummaryResponse;
import com.example.summary.client.ExternalPost;
import com.example.summary.client.ExternalUser;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.UnsupportedEncodingException;
import java.time.Duration;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.serviceUnavailable;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureMockMvc
class UserSummaryApplicationTests {

	private static final String SUMMARY_URL = "/users/{id}/summary";
	private static final String POSTS_READ_TIMEOUT = "500ms";
	private static final String POSTS_TOTAL_TIMEOUT = "500ms";
	@RegisterExtension
	static WireMockExtension wireMock = WireMockExtension.newInstance()
			.options(wireMockConfig().dynamicPort())
			.build();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	JsonMapper jsonMapper;

	@DynamicPropertySource
	static void dynamicProperties(DynamicPropertyRegistry registry) {
		registry.add("client.users.base-url", wireMock::baseUrl);
		registry.add("client.posts.base-url", wireMock::baseUrl);
		registry.add("client.posts.read-timeout", ()-> POSTS_READ_TIMEOUT);
		registry.add("summary.posts-total-timeout", ()-> POSTS_TOTAL_TIMEOUT);
	}

	@Test
	void contextLoads() {
	}

	@Test
	void testHappyPath() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, "test", null, null));
		mockExternalPostsResponse(List.of(new ExternalPost(10, 1, "title", "body")), 1);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		assertThat(result).hasStatusOk();
		String body = result.getResponse().getContentAsString();
		UserSummaryResponse summaryResponse = jsonMapper.readValue(body, UserSummaryResponse.class);
		assertThat(summaryResponse).isNotNull();
		assertThat(summaryResponse.id()).isEqualTo(1);
		assertThat(summaryResponse.name()).isEqualTo("test");
		assertThat(summaryResponse.posts()).isNotNull();
		assertThat(summaryResponse.posts().status()).isEqualTo(PostsStatus.OK);
		assertThat(summaryResponse.posts().items()).containsExactly(new PostItem(10, "title", "body"));
	}

	@Test
	void testPostService_unavailable() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, null, null, null));
		mockExternalPostsServiceUnavailable(1);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		assertThat(result).hasStatusOk();
		String body = result.getResponse().getContentAsString();
		UserSummaryResponse summaryResponse = jsonMapper.readValue(body, UserSummaryResponse.class);
		assertThat(summaryResponse).isNotNull();
		assertThat(summaryResponse.id()).isEqualTo(1);
		assertThat(summaryResponse.posts()).isNotNull();
		assertThat(summaryResponse.posts().status()).isEqualTo(PostsStatus.UNAVAILABLE);
		wireMock.verify(2, getRequestedFor(urlPathEqualTo("/posts")));
	}

	@Test
	void testPostService_badRequest_noRetry() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, null, null, null));
		mockExternalPostsServiceResponseWithStatus(400, 1);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		assertThat(result).hasStatusOk();
		String body = result.getResponse().getContentAsString();
		UserSummaryResponse summaryResponse = jsonMapper.readValue(body, UserSummaryResponse.class);
		assertThat(summaryResponse).isNotNull();
		assertThat(summaryResponse.id()).isEqualTo(1);
		assertThat(summaryResponse.posts()).isNotNull();
		assertThat(summaryResponse.posts().status()).isEqualTo(PostsStatus.UNAVAILABLE);
		wireMock.verify(1, getRequestedFor(urlPathEqualTo("/posts")));
	}

	@Test
	void testPostService_ok_withDelayLessThanLimit() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, "test", null, null));
		mockExternalPostsResponseWithDelay(List.of(), 1, 100);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		assertThat(result).hasStatusOk();
		String body = result.getResponse().getContentAsString();
		UserSummaryResponse summaryResponse = jsonMapper.readValue(body, UserSummaryResponse.class);
		assertThat(summaryResponse).isNotNull();
		assertThat(summaryResponse.id()).isEqualTo(1);
		assertThat(summaryResponse.name()).isEqualTo("test");
		assertThat(summaryResponse.posts()).isNotNull();
		assertThat(summaryResponse.posts().status()).isEqualTo(PostsStatus.OK);
		wireMock.verify(1, getRequestedFor(urlPathEqualTo("/posts")));
	}

	@Test
	void testPostService_unavailable_withDelayMoreThanLimit() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, null, null, null));
		mockExternalPostsResponseWithDelay(List.of(), 1, 3000);
		long start = System.nanoTime();
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();
		Duration responseTime = Duration.ofNanos(System.nanoTime() - start);

		assertThat(result).hasStatusOk();
		assertThat(responseTime).isLessThan(Duration.ofSeconds(2));
		String body = result.getResponse().getContentAsString();
		UserSummaryResponse summaryResponse = jsonMapper.readValue(body, UserSummaryResponse.class);
		assertThat(summaryResponse).isNotNull();
		assertThat(summaryResponse.id()).isEqualTo(1);
		assertThat(summaryResponse.posts()).isNotNull();
		assertThat(summaryResponse.posts().status()).isEqualTo(PostsStatus.UNAVAILABLE);
		wireMock.verify(1, getRequestedFor(urlPathEqualTo("/posts")));
	}

	@Test
	void testPostService_retrySucceeds() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, "test", null, null));
		mockExternalPostsServiceUnavailableOnceThenOk(List.of(), 1);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		assertThat(result).hasStatusOk();
		String body = result.getResponse().getContentAsString();
		UserSummaryResponse summaryResponse = jsonMapper.readValue(body, UserSummaryResponse.class);
		assertThat(summaryResponse).isNotNull();
		assertThat(summaryResponse.id()).isEqualTo(1);
		assertThat(summaryResponse.posts()).isNotNull();
		assertThat(summaryResponse.posts().status()).isEqualTo(PostsStatus.OK);
		wireMock.verify(2, getRequestedFor(urlPathEqualTo("/posts")));
	}

	@Test
	void testUserService_notFound() throws UnsupportedEncodingException {
		mockExternalUserResponseWithStatus(404);
		mockExternalPostsResponse(List.of(), 1);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(result).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		String body = result.getResponse().getContentAsString();
		JsonNode problem = jsonMapper.readTree(body);
		assertThat(problem.get("code").asString()).isEqualTo("USER_NOT_FOUND");
	}

	@Test
	void testUserService_serverError() throws UnsupportedEncodingException {
		mockExternalUserResponseWithStatus(500);
		mockExternalPostsResponse(List.of(), 1);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		assertThat(result).hasStatus(HttpStatus.BAD_GATEWAY);
		String body = result.getResponse().getContentAsString();
		JsonNode problem = jsonMapper.readTree(body);
		assertThat(problem.get("code").asString()).isEqualTo("USER_SERVICE_ERROR");
	}



	private void mockExternalUserResponse(ExternalUser externalUser) {
		wireMock.stubFor(get(urlPathEqualTo("/users/1"))
				.willReturn(okJson(jsonMapper.writeValueAsString(externalUser))));
	}

	private void mockExternalUserResponseWithStatus(int status) {
		wireMock.stubFor(get(urlPathEqualTo("/users/1"))
				.willReturn(aResponse().withStatus(status)));
	}


	private void mockExternalPostsResponse(List<ExternalPost> posts, long userId) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.willReturn(okJson(jsonMapper.writeValueAsString(posts))));
	}
	private void mockExternalPostsResponseWithDelay(List<ExternalPost> posts, long userId, int delay) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.willReturn(okJson(jsonMapper.writeValueAsString(posts)).withFixedDelay(delay)));
	}

	private void mockExternalPostsServiceUnavailable(long userId) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.willReturn(serviceUnavailable()));
	}

	private void mockExternalPostsServiceUnavailableOnceThenOk(List<ExternalPost> posts, long userId) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.inScenario("posts-retry")
				.whenScenarioStateIs(STARTED)
				.willReturn(serviceUnavailable())
				.willSetStateTo("posts-recovered"));
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.inScenario("posts-retry")
				.whenScenarioStateIs("posts-recovered")
				.willReturn(okJson(jsonMapper.writeValueAsString(posts))));
	}

	private void mockExternalPostsServiceResponseWithStatus(int status, long userId) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.willReturn(aResponse().withStatus(status)));
	}
}
