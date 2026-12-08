package com.rickrone.logiflow.ai;

import com.rickrone.logiflow.model.vo.MaterialVO;
import com.rickrone.logiflow.model.vo.OrderVO;
import com.rickrone.logiflow.service.MaterialService;
import com.rickrone.logiflow.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 物资查询工具集：通过 Spring AI Tool Calling 暴露给 AI 模型的数据入口。
 *
 * <p>模型无法直接访问数据库，遇到「某物资还剩多少」这类问题时，会调用这里的
 * 方法查询实时库存，而不是编造答案。{@code @Tool} 的描述决定模型「何时调用」，
 * {@code @ToolParam} 的描述决定模型「怎么传参」，两者对模型而言都是提示词，
 * 所以要写具体，不能省略。</p>
 *
 * <p>注意：标注 {@code @Component} 只是把本类交给 Spring 管理，模型并不会自动
 * 看到这些工具；需要在 ChatClient 发起请求时显式注册，工具才会生效。</p>
 *
 * <p>权限约定：工具是 AI 访问业务数据的旁路，必须和普通接口保持同样的数据范围。
 * 当前登录用户由 ChatClient 通过 {@link ToolContext} 传入，禁止在工具里直接查全表。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MaterialTools {
  /** ToolContext 中当前登录用户名的键，由 AiChatController 写入 */
  public static final String CTX_USERNAME = "username";

  private final MaterialService materialService;
  private final OrderService orderService;

  /**
   * 按关键词 / 分类检索物资及当前库存。
   *
   * <p>只读查询，不修改任何数据；固定取第一页 20 条，避免超长结果挤占模型上下文。</p>
   */
  @Tool(description = "根据关键词或分类查询仓库物资列表及当前库存数量")
  public List<MaterialVO> searchMaterials(
          @ToolParam(description = "物资名称或编码关键词，可为空", required = false) String keyword,
          @ToolParam(description = "物资分类，可为空",  required = false) String category
  ) {
    return materialService.getMaterialPage(1, 20, keyword, category).getRecords();
  }

  /**
   * 按订单号查询当前登录用户自己的订单。
   *
   * <p>查询必须带 userId 条件；如果只按 orderNo 查，任何登录用户都能通过 AI
   * 拿到他人订单，绕过 /api/orders/page 的数据隔离。</p>
   */
  @Tool(description = """
          根据订单流水号查询当前登录用户自己的物资申领订单。
          只能查询当前用户提交的订单，不能查询他人订单。
          返回 null 表示订单不存在或不属于当前用户，不要猜测订单状态。
          状态说明：0-排队处理中，1-已完成，2-库存不足失败，3-超时关闭。""")
  public OrderVO getOrderByOrderNo(
          @ToolParam(description = "订单流水号，例如 LF173...") String orderNo,
          ToolContext toolContext) {
    String username = (String) toolContext.getContext().get(CTX_USERNAME);
    if (username == null || username.isBlank()) {
      return null;
    }
    log.debug("AI 查询订单：user={}, orderNo={}", username, orderNo);
    return orderService.getMyOrderByOrderNo(username, orderNo);
  }
}
