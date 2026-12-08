package com.rickrone.logiflow.controller;

import com.rickrone.logiflow.ai.MaterialTools;
import com.rickrone.logiflow.ai.ResilientRagAdvisor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

@Slf4j
@RestController
@RequestMapping("/api/ai")
public class AiChatController {
  /** SSE 事件名：思考增量、正文增量、错误 */
  private static final String EVENT_REASONING = "reasoning";
  private static final String EVENT_MESSAGE = "message";
  private static final String EVENT_ERROR = "error";

  /** Spring AI 把 DeepSeek 的 reasoning_content 放进 Generation 元数据，键名固定 */
  private static final String REASONING_METADATA_KEY = "reasoningContent";

  /** 会话 ID 格式：只允许字母、数字、下划线和短横线，最长 64，防止构造超长或特殊字符的 memory key */
  private static final Pattern CONVERSATION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

  /** 模型名与温度：prompt 级 options 需要一并带上，避免覆盖全局默认值 */
  private final String model;
  private final Double temperature;
  private final ChatClient chatClient;

  public AiChatController(ChatClient.Builder chatClientBuilder,
                          ChatMemory chatMemory,
                          MaterialTools materialTools,
                          VectorStore vectorStore,
                          @Value("${spring.ai.openai.chat.model:deepseek-flash}") String model,
                          @Value("${spring.ai.openai.chat.temperature:0.7}") Double temperature) {
    this.model = model;
    this.temperature = temperature;
    this.chatClient = chatClientBuilder
            .defaultSystem("""
                    你是 LogiFlow 仓储与物资管理智能助手。
                    1. 涉及物资库存、物料信息或申领订单状态查询时，优先调用可用工具获取真实数据，不要编造库存数字。
                    2. 若消息中附带了【知识库片段】，涉及制度、流程、规则的问题优先依据片段回答，并注明依据的文档。
                    3. 知识库片段与工具查询结果冲突时，以工具的实时数据为准。
                    4. 片段中没有的信息如实说明不知道，不要编造制度条款。
                    5. 结合上下文对话回答用户问题，保持简洁准确。
                    """)
            .defaultAdvisors(
                    MessageChatMemoryAdvisor.builder(chatMemory).build(),
                    // RAG 检索增强：把用户问题向量化，检索最相似的 topK 片段拼进 prompt；
                    // 外层 ResilientRagAdvisor 负责在 Ollama 不可用时降级为普通对话
                    new ResilientRagAdvisor(
                            QuestionAnswerAdvisor.builder(vectorStore)
                                    .searchRequest(SearchRequest.builder()
                                            .topK(4)                  // 取最相似的 4 个片段，过多会挤占上下文
                                            .similarityThreshold(0.3) // 相似度低于该值的片段直接丢弃，可按效果调整
                                            .build())
                                    // 默认模板是英文指令，与系统提示词里的「知识库片段」对不上，换成中文模板
                                    .promptTemplate(new PromptTemplate("""
                                            {query}

                                            以下是检索到的【知识库片段】：
                                            ---------------------
                                            {question_answer_context}
                                            ---------------------
                                            请优先依据上述片段回答；片段中没有的信息如实说明不知道，不要编造。
                                            """))
                                    .build()))
            .defaultTools(materialTools)
            .build();
  }

  /**
   * SSE 流式对话接口
   * GET /api/ai/chat/stream?conversationId=...&message=你好&thinking=true
   *
   * <p>thinking 控制 DeepSeek 的思考模式：true 时通过 extraBody 透传
   * {@code {"thinking":{"type":"enabled"}}}，false 时传 disabled（DeepSeek 默认开启）。
   * 思考内容以 event: reasoning 推送，正文以 event: message 推送，
   * 前端据此把“思考过程”和“回答正文”分区展示。</p>
   *
   * <p>conversationId 必须由前端提供并通过格式校验；服务端用
   * {@code username + ":" + conversationId} 作为记忆 key，防止跨用户读取对话上下文。</p>
   */
  @GetMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public Flux<ServerSentEvent<String>> streamChat(
          @RequestParam(required = false) String conversationId,
          @RequestParam String message,
          @RequestParam(defaultValue = "true") boolean thinking,
          Authentication authentication) {
    // 工具层通过 ToolContext 拿到当前用户，查询范围必须与普通接口一致
    String username = authentication == null ? "" : authentication.getName();
    if (username.isBlank()) {
      return Flux.just(sseEvent(EVENT_ERROR, "登录状态无效，请重新登录"));
    }
    // 会话 ID 由前端生成，不合法时用 SSE 错误事件返回，保持流式协议一致
    if (conversationId == null || !CONVERSATION_ID_PATTERN.matcher(conversationId).matches()) {
      return Flux.just(sseEvent(EVENT_ERROR, "会话 ID 不合法"));
    }

    // 记忆 key 绑定登录用户：即使拿到他人的 conversationId，也无法读取对方的对话上下文
    String memoryKey = username + ":" + conversationId;
    log.info("用户 [{}] 会话 [{}] 收到流式请求，thinking={}，消息长度={}",
            username, conversationId, thinking, message.length());

    // 流式响应里的 reasoningContent 是累计值，记录已推送长度，只把增量发给前端
    AtomicInteger sentReasoningLength = new AtomicInteger();

    return chatClient.prompt()
            .user(message)
            // Spring AI 2.0 的 options() 接收 ChatOptions.Builder，而不是 build 后的对象
            .options(OpenAiChatOptions.builder()
                    .model(model)
                    // 思考模式下 temperature 不生效；关闭思考后恢复为配置值
                    .temperature(temperature)
                    // DeepSeek 专有字段，OpenAI 兼容协议下通过额外请求体透传
                    .extraBody(Map.of("thinking", Map.of("type", thinking ? "enabled" : "disabled"))))
            // 通过 advisor 参数指定当前会话 ID，实现多轮记忆隔离
            .advisors(spec -> spec.param(ChatMemory.CONVERSATION_ID, memoryKey))
            // 把当前登录用户传给工具层，避免 AI 工具绕过接口的数据隔离
            .toolContext(Map.of(MaterialTools.CTX_USERNAME, username))
            .stream()
            // 用 chatResponse() 而不是 content()，否则拿不到 thinking 的元数据
            .chatResponse()
            .concatMap(response -> {
              // 最后一个 chunk 可能只带 usage、没有 generation，判空避免 NPE
              if (response.getResult() == null) {
                return Flux.empty();
              }
              String reasoning = (String) response.getResult().getOutput()
                      .getMetadata().get(REASONING_METADATA_KEY);
              String content = response.getResult().getOutput().getText();

              List<ServerSentEvent<String>> events = new ArrayList<>(2);
              if (reasoning != null) {
                int sent = sentReasoningLength.get();
                if (reasoning.length() > sent) {
                  sentReasoningLength.set(reasoning.length());
                  events.add(sseEvent(EVENT_REASONING, reasoning.substring(sent)));
                }
              }
              if (content != null && !content.isEmpty()) {
                events.add(sseEvent(EVENT_MESSAGE, content));
              }
              return Flux.fromIterable(events);
            })
            .onErrorResume(ex -> {
              log.error("AI 流式输出异常 id=[{}]", conversationId, ex);
              return Flux.just(sseEvent(EVENT_ERROR, "流式响应中断，请稍后重试"));
            });
  }

  /** 构造一个带事件名的 SSE 事件 */
  private static ServerSentEvent<String> sseEvent(String event, String data) {
    return ServerSentEvent.<String>builder()
            .event(event)
            .data(data)
            .build();
  }
}
