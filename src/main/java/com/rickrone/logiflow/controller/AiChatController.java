package com.rickrone.logiflow.controller;

import com.rickrone.logiflow.ai.MaterialTools;
import com.rickrone.logiflow.ai.ResilientRagAdvisor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@Slf4j
@RestController
@RequestMapping("/api/ai")
public class AiChatController {
  private final ChatClient chatClient;

  public AiChatController(ChatClient.Builder chatClientBuilder,
                          ChatMemory chatMemory,
                          MaterialTools materialTools,
                          VectorStore vectorStore) {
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
   * GET /api/ai/chat/stream?message=你好
   */
  @GetMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public Flux<String> streamChat(
          @RequestParam(defaultValue = "default-session") String conversationId,
          @RequestParam String message) {
    log.info("会话 [{}] 收到流式请求: {}", conversationId, message);
    return chatClient.prompt()
            .user(message)
            // 通过 advisor 参数指定当前会话 ID，实现多轮记忆隔离
            .advisors(spec -> spec.param(ChatMemory.CONVERSATION_ID, conversationId))
            .stream()
            .content()
            .onErrorResume(ex -> {
              log.error("AI 流式输出异常 id=[{}]", conversationId, ex);
              return Flux.just("[流式响应中断，请稍后重试]");
            });
  }
}
