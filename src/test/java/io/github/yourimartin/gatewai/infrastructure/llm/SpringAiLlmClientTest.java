package io.github.yourimartin.gatewai.infrastructure.llm;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Set;
import io.github.yourimartin.gatewai.domain.model.llm.SamplingParameters;
import java.util.List;
import java.util.function.Consumer;

import io.github.yourimartin.gatewai.domain.model.llm.LlmMessage;
import io.github.yourimartin.gatewai.domain.model.llm.LlmRequest;
import io.github.yourimartin.gatewai.domain.model.llm.LlmResponse;
import io.github.yourimartin.gatewai.domain.model.routing.RequestEmbeddingMemo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;

@ExtendWith(MockitoExtension.class)
class SpringAiLlmClientTest {

  @Mock
  private ChatClient.Builder chatClientBuilder;
  @Mock
  private ChatClient chatClient;
  @Mock
  private ChatClient.ChatClientRequestSpec requestSpec;
  @Mock
  private ChatClient.CallResponseSpec callResponseSpec;

  @Captor
  private ArgumentCaptor<List<Message>> messagesCaptor;

  private SpringAiLlmClient llmClient;

  @BeforeEach
  void setUp() {
    when(chatClientBuilder.defaultAdvisors(anyList())).thenReturn(chatClientBuilder);
    when(chatClientBuilder.build()).thenReturn(chatClient);
    llmClient = new SpringAiLlmClient(chatClientBuilder, List.of());
  }

  private void stubFluentChain(ChatResponse response) {
    when(chatClient.prompt()).thenReturn(requestSpec);
    when(requestSpec.messages(anyList())).thenReturn(requestSpec);
    when(requestSpec.options(any())).thenReturn(requestSpec);
    when(requestSpec.call()).thenReturn(callResponseSpec);
    when(callResponseSpec.chatResponse()).thenReturn(response);
  }

  @Test
  void callMapsRolesToCorrectSpringAiMessageTypes() {
    stubFluentChain(buildChatResponse());

    LlmRequest request = new LlmRequest("claude-3",
        List.of(
            new LlmMessage("system", "Be helpful"),
            new LlmMessage("user", "Hello"),
            new LlmMessage("assistant", "Hi")
        ), null, null);

    llmClient.call(request);

    verify(requestSpec).messages(messagesCaptor.capture());
    List<Message> captured = messagesCaptor.getValue();
    assertEquals(3, captured.size());
    assertInstanceOf(SystemMessage.class, captured.get(0));
    assertInstanceOf(UserMessage.class, captured.get(1));
    assertInstanceOf(AssistantMessage.class, captured.get(2));
  }

  @Test
  void callBindsTheEmbeddingMemoAroundTheAdvisorChain() {
    // The memo must be bound while the advisors run, so the cache advisor and
    // the router share the user text's vector (v2 batch 0.2).
    var boundInsideChain = new boolean[]{false};
    when(chatClient.prompt()).thenReturn(requestSpec);
    when(requestSpec.messages(anyList())).thenReturn(requestSpec);
    when(requestSpec.options(any())).thenReturn(requestSpec);
    when(requestSpec.call()).thenReturn(callResponseSpec);
    when(callResponseSpec.chatResponse()).thenAnswer(invocation -> {
      boundInsideChain[0] = RequestEmbeddingMemo.current().isPresent();
      return buildChatResponse();
    });

    llmClient.call(new LlmRequest("claude-3",
        List.of(new LlmMessage("user", "Hello")), null, null));

    assertTrue(boundInsideChain[0]);
    // ...and unbound again once the request is done.
    assertFalse(RequestEmbeddingMemo.current().isPresent());
  }

  @Test
  void callExtractsResponseFieldsCorrectly() {
    stubFluentChain(buildChatResponse());

    LlmRequest request = new LlmRequest("claude-3",
        List.of(new LlmMessage("user", "Hello")), 0.7, 256);

    LlmResponse response = llmClient.call(request);

    assertEquals("claude-3-sonnet", response.model());
    assertEquals("Hello from Claude!", response.content());
    // ADR 0014: the client gets the OpenAI value, not Anthropic's end_turn.
    assertEquals("stop", response.finishReason());
    assertEquals(10, response.promptTokens());
    assertEquals(5, response.completionTokens());
    assertEquals(15, response.totalTokens());
    assertFalse(response.cacheHit());
  }

  @Test
  void callDetectsCacheHitFlagFromMetadata() {
    ChatResponseMetadata meta = ChatResponseMetadata.builder()
        .model("claude-3-sonnet")
        .usage(new DefaultUsage(10, 5))
        .keyValue(LlmResponse.CACHE_HIT_METADATA_KEY, Boolean.TRUE)
        .build();
    Generation generation = new Generation(
        new AssistantMessage("From cache"),
        ChatGenerationMetadata.builder().finishReason("stop").build());
    stubFluentChain(new ChatResponse(List.of(generation), meta));

    LlmResponse response = llmClient.call(new LlmRequest("claude-3",
        List.of(new LlmMessage("user", "Hello")), null, null));

    assertTrue(response.cacheHit());
  }

  @Test
  void callForwardsStopSequencesAsAnOption() {
    stubFluentChain(buildChatResponse());
    ArgumentCaptor<ChatOptions.Builder<?>> options = ArgumentCaptor.captor();

    llmClient.call(new LlmRequest("claude-3", List.of(new LlmMessage("user", "Hello")),
        null, null, List.of("END"), null));

    verify(requestSpec).options(options.capture());
    assertEquals(List.of("END"), options.getValue().build().getStopSequences());
  }

  @Test
  void callHandsTheEndUserToTheAdvisorChainNotToTheModel() {
    stubFluentChain(buildChatResponse());
    when(requestSpec.advisors(ArgumentMatchers.<Consumer<ChatClient.AdvisorSpec>>any()))
        .thenReturn(requestSpec);
    ArgumentCaptor<Consumer<ChatClient.AdvisorSpec>> spec = ArgumentCaptor.captor();

    llmClient.call(new LlmRequest("claude-3", List.of(new LlmMessage("user", "Hello")),
        null, null, null, "end-user-7"));

    verify(requestSpec).advisors(spec.capture());
    ChatClient.AdvisorSpec advisors = mock(ChatClient.AdvisorSpec.class);
    spec.getValue().accept(advisors);
    verify(advisors).param(LlmRequest.END_USER_CONTEXT_KEY, "end-user-7");
  }

  @Test
  void callWithoutAnEndUserAddsNoAdvisorParameter() {
    stubFluentChain(buildChatResponse());

    llmClient.call(new LlmRequest("claude-3", List.of(new LlmMessage("user", "Hello")),
        null, null));

    verify(requestSpec, never())
        .advisors(ArgumentMatchers.<Consumer<ChatClient.AdvisorSpec>>any());
  }

  @Test
  void callReadsTheCacheOutcomeForTheResponseHeader() {
    ChatResponseMetadata meta = ChatResponseMetadata.builder()
        .model("claude-3-sonnet")
        .usage(new DefaultUsage(10, 5))
        .keyValue(LlmResponse.CACHE_OUTCOME_METADATA_KEY, "BYPASS")
        .build();
    Generation generation = new Generation(new AssistantMessage("Fresh"),
        ChatGenerationMetadata.builder().finishReason("STOP").build());
    stubFluentChain(new ChatResponse(List.of(generation), meta));

    LlmResponse response = llmClient.call(new LlmRequest("gpt",
        List.of(new LlmMessage("user", "Hello")), null, null));

    assertEquals("BYPASS", response.cacheOutcome());
    assertEquals("stop", response.finishReason());
    assertThat(response.routedModel()).as("the router stamped nothing").isNull();
  }

  @Test
  void callReadsTheRegistryModelTheRouterChose() {
    ChatResponseMetadata meta = ChatResponseMetadata.builder()
        .model("mistral-small-2509")
        .usage(new DefaultUsage(10, 5))
        .keyValue(LlmResponse.ROUTED_MODEL_METADATA_KEY, "mistral-small")
        .build();
    Generation generation = new Generation(new AssistantMessage("Routed"),
        ChatGenerationMetadata.builder().finishReason("STOP").build());
    stubFluentChain(new ChatResponse(List.of(generation), meta));

    LlmResponse response = llmClient.call(new LlmRequest("auto",
        List.of(new LlmMessage("user", "Hello")), null, null));

    // The registry id, not the provider's dated name: the counterfactual prices it.
    assertThat(response.routedModel()).isEqualTo("mistral-small");
    assertThat(response.model()).isEqualTo("mistral-small-2509");
  }

  private static ChatResponse buildChatResponse() {
    ChatGenerationMetadata genMeta = ChatGenerationMetadata.builder()
        .finishReason("end_turn")
        .build();

    Generation generation = new Generation(
        new AssistantMessage("Hello from Claude!"), genMeta);

    ChatResponseMetadata responseMeta = ChatResponseMetadata.builder()
        .model("claude-3-sonnet")
        .usage(new DefaultUsage(10, 5))
        .build();

    return new ChatResponse(List.of(generation), responseMeta);
  }

  @Test
  void callForwardsTheSamplingParametersAsOptions() {
    stubFluentChain(buildChatResponse());
    ArgumentCaptor<ChatOptions.Builder<?>> options = ArgumentCaptor.captor();

    llmClient.call(new LlmRequest("claude-3", List.of(new LlmMessage("user", "Hello")),
        0.5, 64, null, null, new SamplingParameters(0.9, 0.1, 0.2, 7L), Set.of()));

    verify(requestSpec).options(options.capture());
    ChatOptions built = options.getValue().build();
    assertThat(built.getTopP()).isEqualTo(0.9);
    assertThat(built.getPresencePenalty()).isEqualTo(0.1);
    assertThat(built.getFrequencyPenalty()).isEqualTo(0.2);
    assertThat(GatewaiChatOptions.seedOf(built)).isEqualTo(7L);
  }

  @Test
  void aToolMessageIsNeverTurnedIntoAUserMessage() {
    assertThatThrownBy(() -> llmClient.call(new LlmRequest("claude-3",
        List.of(new LlmMessage("tool", "18 degrees")), null, null)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("tool");
  }
}
