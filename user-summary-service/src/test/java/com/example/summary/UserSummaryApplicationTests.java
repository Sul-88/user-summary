package com.example.summary;

import com.example.summary.api.model.PostsStatus;
import com.example.summary.api.model.UserSummaryResponse;
import com.example.summary.client.ExternalPost;
import com.example.summary.client.ExternalUser;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import java.io.UnsupportedEncodingException;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureMockMvc
class UserSummaryApplicationTests {

	private static final String SUMMARY_URL = "/users/{id}/summary";
	private static final String POSTS_READ_TIMEOUT = "1500";
	@Autowired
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
		registry.add("client.posts.read-timeout-url", ()-> POSTS_READ_TIMEOUT);
	}

	@AfterEach
	void tearDown() {
		wireMock.resetAll();
	}


	@Test
	void contextLoads() {
	}

	@Test
	void testHappyPath() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, "test", null, null));
		mockExternalPostsResponse(List.of(), 1);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		String body = result.getResponse().getContentAsString();
		UserSummaryResponse summaryResponse = jsonMapper.readValue(body, UserSummaryResponse.class);
		assertThat(summaryResponse).isNotNull();
		assertThat(summaryResponse.id()).isEqualTo(1);
		assertThat(summaryResponse.name()).isEqualTo("test");
		assertThat(summaryResponse.posts()).isNotNull();
		assertThat(summaryResponse.posts().status()).isEqualTo(PostsStatus.OK);
	}

	@Test
	void testPostService_unavailable() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, null, null, null));
		mockExternalPostsServiceUnavailable(1);
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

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
	void testPostService_ok_withDelayMoreEqualToLimit() throws UnsupportedEncodingException {
		mockExternalUserResponse(new ExternalUser(1, null, null, null));
		mockExternalPostsResponseWithDelay(List.of(), 1, Integer.parseInt(POSTS_READ_TIMEOUT));
		MvcTestResult result = mvc.get().uri(SUMMARY_URL, 1).exchange();

		String body = result.getResponse().getContentAsString();
		UserSummaryResponse summaryResponse = jsonMapper.readValue(body, UserSummaryResponse.class);
		assertThat(summaryResponse).isNotNull();
		assertThat(summaryResponse.id()).isEqualTo(1);
		assertThat(summaryResponse.posts()).isNotNull();
		assertThat(summaryResponse.posts().status()).isEqualTo(PostsStatus.UNAVAILABLE);
		wireMock.verify(1, getRequestedFor(urlPathEqualTo("/posts")));
	}



	private void mockExternalUserResponse(ExternalUser externalUser) {
		wireMock.stubFor(get(urlPathEqualTo("/users/1"))
				.willReturn(okJson(jsonMapper.writeValueAsString(externalUser))));
	}


	private void mockExternalPostsResponse(List<ExternalPost> posts, long userId) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.willReturn(okJson(jsonMapper.writeValueAsString(posts))));
	}
	private void mockExternalPostsResponseWithDelay(List<ExternalPost> posts, long userId, int delay) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.willReturn(WireMock.okJson(jsonMapper.writeValueAsString(posts)).withFixedDelay(delay)));
	}

	private void mockExternalPostsServiceUnavailable(long userId) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.willReturn(WireMock.serviceUnavailable()));
	}

	private void mockExternalPostsServiceResponseWithStatus(int status, long userId) {
		wireMock.stubFor(get(urlPathEqualTo("/posts")).withQueryParam("userId", equalTo(Long.toString(userId)))
				.willReturn(WireMock.aResponse().withStatus(status)));
	}
}
