package com.rickrone.logiflow.ai;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;

/**
 * 带降级的 RAG 检索 Advisor。
 *
 * <p>QuestionAnswerAdvisor 在每次请求前都会调用 embedding 做向量检索；
 * Ollama 未启动、模型未拉取或请求超时时，异常会直接中断整次对话。
 * 这里用组合方式包一层：检索失败只记日志并回退到原始请求，
 * 对话继续交给 DeepSeek 处理，只是本次没有知识库上下文。</p>
 */
@Slf4j
public class ResilientRagAdvisor implements BaseAdvisor {
  private final QuestionAnswerAdvisor delegate;

  public ResilientRagAdvisor(QuestionAnswerAdvisor delegate) {
    this.delegate = delegate;
  }

  @Override
  public @NonNull ChatClientRequest before(ChatClientRequest request, AdvisorChain chain) {
    try {
      return delegate.before(request, chain);
    } catch (Exception e) {
      log.warn("知识库检索失败，本次请求降级为普通对话：{}", e.getMessage());
      return request;
    }
  }

  @Override
  public @NonNull ChatClientResponse after(ChatClientResponse response, AdvisorChain chain) {
    //检索失败时 context 中没有检索结果，delegate.after 只是原样透传，不会抛异常
    return delegate.after(response, chain);
  }

  @Override
  public int getOrder() {
    return delegate.getOrder();
  }
}
