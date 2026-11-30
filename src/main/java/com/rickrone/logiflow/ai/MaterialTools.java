package com.rickrone.logiflow.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.rickrone.logiflow.mapper.BizOrderMapper;
import com.rickrone.logiflow.model.entity.BizOrder;
import com.rickrone.logiflow.model.vo.MaterialVO;
import com.rickrone.logiflow.service.MaterialService;
import lombok.RequiredArgsConstructor;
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
 */
@Component
@RequiredArgsConstructor
public class MaterialTools {
  private final MaterialService materialService;
  private final BizOrderMapper bizOrderMapper;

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

  @Tool(description = "根据订单流水号查询物资申领订单的处理状态（0-排队中，1-已完成，2-库存不足失败）")
  public BizOrder getOrderByOrderNo(
          @ToolParam(description = "订单流水号，例如 LF173...") String orderNo
          ) {
    return bizOrderMapper.selectOne(new LambdaQueryWrapper<BizOrder>().eq(BizOrder::getOrderNo, orderNo));
  }
}
