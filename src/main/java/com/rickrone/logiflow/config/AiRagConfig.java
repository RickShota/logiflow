package com.rickrone.logiflow.config;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiRagConfig {
  /**
   * 内存版向量库：向量数据存在 JVM 堆内，进程重启即丢失。
   *
   * <p>返回具体类型 SimpleVectorStore 而不是 VectorStore 接口，是为了让
   * KnowledgeBaseLoader 能调用 save/load 做本地文件持久化；其余组件
   * 仍可按 VectorStore 接口注入，按类型匹配不受影响。</p>
   */
  @Bean
  public SimpleVectorStore vectorStore(EmbeddingModel embeddingModel) {
    return SimpleVectorStore.builder(embeddingModel).build();
  }
}
