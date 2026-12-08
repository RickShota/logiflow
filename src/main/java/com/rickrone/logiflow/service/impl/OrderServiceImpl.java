package com.rickrone.logiflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rickrone.logiflow.common.exception.BusinessException;
import com.rickrone.logiflow.mapper.BizMaterialMapper;
import com.rickrone.logiflow.mapper.BizOrderMapper;
import com.rickrone.logiflow.mapper.SysUserMapper;
import com.rickrone.logiflow.model.dto.OrderCreateDTO;
import com.rickrone.logiflow.model.entity.BizMaterial;
import com.rickrone.logiflow.model.entity.BizOrder;
import com.rickrone.logiflow.model.entity.SysUser;
import com.rickrone.logiflow.model.vo.OrderVO;
import com.rickrone.logiflow.mq.OrderMessage;
import com.rickrone.logiflow.mq.OrderProducer;
import com.rickrone.logiflow.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {
  private final BizOrderMapper bizOrderMapper;
  private final BizMaterialMapper bizMaterialMapper;
  private final SysUserMapper sysUserMapper;
  private final OrderProducer orderProducer;

  @Override
  @Transactional(rollbackFor = Exception.class)
  public String submitOrder(OrderCreateDTO dto, String username) {
    // 1.查当前用户
    SysUser user = requireUser(username);
    // 2.校验物资与库存初筛
    BizMaterial material = bizMaterialMapper.selectById(dto.getMaterialId());
    if (material == null) {
      throw new BusinessException("物资不存在");
    }
    if (material.getStock() < dto.getQuantity()) {
      throw new BusinessException("当前物资库存不足，剩余库存：" + material.getStock());
    }
    // 3.生成唯一订单号并写入初始订单（状态 0：排队处理中）
    String oderNo = "LF" + System.currentTimeMillis() + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    BizOrder order = new BizOrder();
    order.setOrderNo(oderNo);
    order.setMaterialId(material.getId());
    order.setQuantity(dto.getQuantity());
    order.setUserId(user.getId());
    order.setStatus(0);
    order.setRemark(dto.getRemark());
    bizOrderMapper.insert(order);
    // 4.发送异步消息到 RabbitMQ 进行库存扣减
    orderProducer.sendOrderCreateMessage(
        new OrderMessage(oderNo, user.getId(), material.getId(), dto.getQuantity())
    );

    return oderNo;
  }

  @Override
  public Page<OrderVO> getMyOrderPage(String username, long pageNum, long pageSize,
                                      String orderNo, Integer status) {
    // 1. 当前用户：订单按 userId 隔离，避免看到他人的申领记录
    SysUser user = requireUser(username);

    // 2. 组装分页条件：订单号模糊匹配，状态精确匹配，均为可选
    Page<BizOrder> pageParam = new Page<>(pageNum, pageSize);
    LambdaQueryWrapper<BizOrder> query = new LambdaQueryWrapper<>();
    query.eq(BizOrder::getUserId, user.getId());
    if (StringUtils.hasText(orderNo)) {
      query.like(BizOrder::getOrderNo, orderNo);
    }
    if (status != null) {
      query.eq(BizOrder::getStatus, status);
    }
    query.orderByDesc(BizOrder::getId);

    Page<BizOrder> entityPage = bizOrderMapper.selectPage(pageParam, query);

    // 3. 批量取物资名，避免逐条查询的 N+1；已逻辑删除的物资查不到，用占位文案兜底
    Set<Long> materialIds = entityPage.getRecords().stream()
            .map(BizOrder::getMaterialId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    Map<Long, String> materialNames = materialIds.isEmpty()
            ? Map.of()
            : bizMaterialMapper.selectBatchIds(materialIds).stream()
                    .collect(Collectors.toMap(BizMaterial::getId, BizMaterial::getMaterialName));

    // 4. Entity Page -> VO Page，只暴露 VO 中声明的字段
    Page<OrderVO> voPage = new Page<>(entityPage.getCurrent(), entityPage.getSize(), entityPage.getTotal());
    List<OrderVO> records = entityPage.getRecords().stream().map(order -> {
      OrderVO vo = new OrderVO();
      BeanUtils.copyProperties(order, vo);
      vo.setMaterialName(materialNames.getOrDefault(order.getMaterialId(), "物资已删除"));
      return vo;
    }).toList();
    voPage.setRecords(records);
    return voPage;
  }

  @Override
  public OrderVO getMyOrderByOrderNo(String username, String orderNo) {
    // 1. 订单按 userId 隔离，与分页查询保持同一套数据范围
    SysUser user = requireUser(username);

    // 2. 订单号全局唯一，额外加 userId 条件，确保只能查到本人订单
    String normalizedOrderNo = orderNo == null ? null : orderNo.trim();
    if (!StringUtils.hasText(normalizedOrderNo)) {
      return null;
    }
    BizOrder order = bizOrderMapper.selectOne(
        new LambdaQueryWrapper<BizOrder>()
            .eq(BizOrder::getUserId, user.getId())
            .eq(BizOrder::getOrderNo, normalizedOrderNo)
    );
    if (order == null) {
      return null;
    }

    // 3. Entity -> VO，补充物资名，保持与分页查询一致的出参
    BizMaterial material = bizMaterialMapper.selectById(order.getMaterialId());
    OrderVO vo = new OrderVO();
    BeanUtils.copyProperties(order, vo);
    vo.setMaterialName(material == null ? "物资已删除" : material.getMaterialName());
    return vo;
  }

  /**
   * 按用户名查当前用户，不存在时抛业务异常。
   * 所有“我的数据”查询共用这一入口，避免漏掉用户存在性校验。
   */
  private SysUser requireUser(String username) {
    SysUser user = sysUserMapper.selectOne(
        new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username)
    );
    if (user == null) {
      throw new BusinessException("用户不存在");
    }
    return user;
  }
}
