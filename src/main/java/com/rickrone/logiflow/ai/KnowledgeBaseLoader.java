package com.rickrone.logiflow.ai;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.TextReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识库加载器：应用启动后把 classpath:knowledge/ 下的文档切块、向量化并写入向量库。
 *
 * <p>建库与查询必须使用同一个 embedding 模型（当前为 Ollama bge-m3），
 * 换了模型就要删除 data/vector-store.json 重建索引，否则向量空间对不上。</p>
 *
 * <p>向量库是内存态，重启会丢；这里用 SimpleVectorStore 自带的 save/load
 * 缓存到本地文件，避免每次启动都重复调用 embedding 接口。文档内容更新后
 * 同样需要删除缓存文件重建。</p>
 */
@Slf4j
@Component
public class KnowledgeBaseLoader implements ApplicationRunner {
  /** 向量库缓存文件，相对项目运行目录；已在 .gitignore 中忽略 */
  private static final File CACHE_FILE = new File("data/vector-store.json");

  private final SimpleVectorStore vectorStore;

  public KnowledgeBaseLoader(SimpleVectorStore vectorStore) {
    this.vectorStore = vectorStore;
  }

  @Override
  public void run(ApplicationArguments args) {
    try {
      if (CACHE_FILE.exists()) {
        vectorStore.load(CACHE_FILE);
        log.info("向量库缓存已加载：{}", CACHE_FILE.getAbsolutePath());
        return;
      }

      List<Document> documents = readKnowledgeFiles();
      if (documents.isEmpty()) {
        log.warn("knowledge/ 目录下没有文档，跳过知识库索引");
        return;
      }

      // 按 token 切块（默认约 800 token/块，块间保留部分重叠），避免整篇文档超长。
      // 2.0.0-M3 起构造函数已废弃（forRemoval），必须用 builder
      List<Document> chunks = TokenTextSplitter.builder().build().apply(documents);
      vectorStore.add(chunks);

      Files.createDirectories(CACHE_FILE.toPath().getParent());
      vectorStore.save(CACHE_FILE);
      log.info("知识库索引完成：{} 个文档 → {} 个片段，缓存至 {}",
              documents.size(), chunks.size(), CACHE_FILE.getAbsolutePath());
    } catch (Exception e) {
      // Ollama 未启动或模型未拉取时不阻断应用启动，只让 RAG 功能降级；
      // 工具调用（实时库存查询）和普通对话不受影响
      log.error("知识库初始化失败，RAG 检索暂不可用。请确认 Ollama 已启动且已执行 ollama pull bge-m3", e);
    }
  }

  private List<Document> readKnowledgeFiles() throws IOException {
    Resource[] resources = new PathMatchingResourcePatternResolver()
            .getResources("classpath*:knowledge/*.md");
    List<Document> documents = new ArrayList<>();
    for (Resource resource : resources) {
      documents.addAll(new TextReader(resource).get());
    }
    return documents;
  }
}
