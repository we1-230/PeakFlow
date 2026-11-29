package com.zhou.peakflow.service.impl;

import com.alibaba.fastjson.JSON;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhou.peakflow.enums.ProductShelfStatus;
import com.zhou.peakflow.constant.SeckillConstants;
import com.zhou.peakflow.enums.SeckillFlag;
import com.zhou.peakflow.dto.order.SeckillMessageDto;
import com.zhou.peakflow.dto.order.SeckillOrderDto;
import com.zhou.peakflow.dto.product.AddSeckillProductDto;
import com.zhou.peakflow.dto.product.SelectProductDto;
import com.zhou.peakflow.dto.product.UpdateSeckillProductDto;
import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.guard.ProductOperateGuard;
import com.zhou.peakflow.mapper.CartMapper;
import com.zhou.peakflow.mapper.ProductMapper;
import com.zhou.peakflow.pojo.Order;
import com.zhou.peakflow.pojo.Product;
import com.zhou.peakflow.service.ProductService;
import com.zhou.peakflow.service.SeckillOrderService;
import com.zhou.peakflow.vo.PageVo;
import com.zhou.peakflow.vo.SeckillResultVo;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.redisson.client.RedisException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import javax.annotation.PostConstruct;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static com.zhou.peakflow.constant.CacheExpireConstants.*;
import static com.zhou.peakflow.constant.OrderConstants.SECKILL_TOPIC;
import static com.zhou.peakflow.constant.RedisKeyConstant.CART;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_ORDER_SUCCESS;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_PRODUCT_DETAIL;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_PRODUCT_PAGE;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_RESULT;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_STOCK;
import static com.zhou.peakflow.enums.ResultCode.SYSTEM_ERROR;

@Slf4j
@Service
@RequiredArgsConstructor
public class SeckillOrderServiceImpl implements SeckillOrderService {
    private final RedisTemplate<String, Object> redisTemplate;
    private final StringRedisTemplate stringRedisTemplate;
    private final ProductService productService;

    private final ProductOperateGuard productOperateGuard;
    private final CartMapper cartMapper;
    private final RedissonClient redissonClient;
    private final RocketMQTemplate rocketMQTemplate;
    private final ProductMapper productMapper;
    private final SeckillOrderTxService seckillOrderTxService;
    private final MeterRegistry meterRegistry;

    private DefaultRedisScript<Long> stockDecrScript;

    private static final String LOG_PREFIX = "【秒杀服务】";

    private static final String SECKILL_STOCK_KEY = SECKILL_STOCK + ":";

    private static final String CART_KEY_PREFIX = CART + ":";

    private static final long STOCK_KEY_MISSING = -2L;

    @PostConstruct
    public void initLua() {
        stockDecrScript = new DefaultRedisScript<>();
        stockDecrScript.setResultType(Long.class);
        stockDecrScript.setScriptSource(new ResourceScriptSource(
                new ClassPathResource("lua/seckill_decr.lua")));
    }

    @Override
    public String seckill(Long userId, SeckillOrderDto dto) {
        return doSeckill(userId, dto);
    }

    // 入口：门闩防重 -> 商品校验 -> Redis 预扣 -> 发 MQ
    // DB 落库由消费者异步完成，接口不等待
    private String doSeckill(Long userId, SeckillOrderDto dto) {
        Long productId = dto.getProductId();
        log.info("{}开始秒杀，userId={}, productId={}", LOG_PREFIX, userId, productId);

        if (!acquirePurchaseGate(userId, productId)) {
            throw new BusinessException("您已参与过该秒杀活动");
        }

        Product product = getProductDetail(productId);
        if (product == null) {
            releasePurchaseGate(userId, productId);
            throw new BusinessException("商品不存在");
        }

        try {
            validateSeckillProduct(product);
        } catch (BusinessException e) {
            releasePurchaseGate(userId, productId);
            throw new BusinessException(e.getMessage());
        }

        deductStock(productId, userId);

        String requestId = generateRequestId();
        saveWaitingResult(requestId);
        SeckillMessageDto msg = SeckillMessageDto.builder()
                .userId(userId)
                .productId(productId)
                .addressId(dto.getAddressId())
                .requestId(requestId)
                .build();

        try {
            sendSeckillMessage(msg);
            log.info("{}秒杀请求已通过MQ异步处理，userId={}, productId={}, requestId={}",
                    LOG_PREFIX, userId, productId, requestId);
            return requestId;
        } catch (Exception e) {
            log.warn("{}MQ发送失败，不回滚Redis预扣（降级同步落库会照常扣DB，两边各扣一次保持一致），"
                            + "直接降级同步落库，userId={}, productId={}",
                    LOG_PREFIX, userId, productId, e);
            degradeToSyncCreate(userId, productId, requestId, msg);
            return requestId;
        }
    }

    @Override
    public SeckillResultVo getSeckillResult(String requestId) {
        String json = stringRedisTemplate.opsForValue().get(SECKILL_RESULT + ":" + requestId);
        if (json == null || json.isEmpty()) {
            return SeckillResultVo.waiting();
        }
        SeckillResultVo result = JSON.parseObject(json, SeckillResultVo.class);
        return result == null ? SeckillResultVo.waiting() : result;
    }

    // 购买权门闩：同一用户同一商品只放行一次
    private boolean acquirePurchaseGate(Long userId, Long productId) {
        Boolean acquired = stringRedisTemplate.opsForValue()
                .setIfAbsent(SECKILL_ORDER_SUCCESS + ":" + userId + ":" + productId, "1",
                        SECKILL_IDEMPOTENT_HOURS, TimeUnit.HOURS);
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public void releasePurchaseGate(Long userId, Long productId) {
        stringRedisTemplate.delete(SECKILL_ORDER_SUCCESS + ":" + userId + ":" + productId);
    }

    // syncSend 只等 Broker ACK，不等待消费者落库
    private void sendSeckillMessage(SeckillMessageDto msg) {
        SendResult sendResult = rocketMQTemplate.syncSend(SECKILL_TOPIC, msg,
                SeckillConstants.MQ_SEND_TIMEOUT_MILLIS);
        if (!SendStatus.SEND_OK.equals(sendResult.getSendStatus())) {
            throw new BusinessException("MQ发送失败，状态=" + sendResult.getSendStatus());
        }
    }

    private void degradeToSyncCreate(Long userId, Long productId, String requestId, SeckillMessageDto msg) {
        try {
            Order order = seckillOrderTxService.createSeckillOrder(userId, productId, msg.getAddressId());
            seckillOrderTxService.writeSuccessResult(requestId, order.getId(), order.getOrderNo());
            sendTimeoutMessageQuietly(order.getId());
            log.info("{}同步降级落库成功，userId={}, productId={}, orderNo={}",
                    LOG_PREFIX, userId, productId, order.getOrderNo());
        } catch (BusinessException e) {
            releasePurchaseGate(userId, productId);
            seckillOrderTxService.writeFailResult(requestId, e.getMessage());
            log.warn("{}同步降级业务失败，requestId={}, userId={}, productId={}, reason={}",
                    LOG_PREFIX, requestId, userId, productId, e.getMessage());
        } catch (Exception e) {
            releasePurchaseGate(userId, productId);
            seckillOrderTxService.writeFailResult(requestId, "系统繁忙，请稍后重试");
            log.error("{}同步降级落库异常，requestId={}, userId={}, productId={}",
                    LOG_PREFIX, requestId, userId, productId, e);
        }
    }

    private void sendTimeoutMessageQuietly(Long orderId) {
        try {
            seckillOrderTxService.sendSeckillTimeoutDelayMessage(orderId);
        } catch (Exception e) {
            log.error("{}超时消息发送失败，该订单无法自动关单，需人工关注，orderId={}", LOG_PREFIX, orderId, e);
        }
    }

    @Override
    public PageVo<Product> getSeckillProducts(SelectProductDto dto) {
        Integer pageNum = dto.getPageNum();
        Integer pageSize = dto.getPageSize() != null ? dto.getPageSize() : SeckillConstants.DEFAULT_PAGE_SIZE;
        if (pageSize > 100) {
            pageSize = 100;
        }
        try {
            return getSeckillProductsWithCache(dto, pageNum, pageSize);
        } catch (QueryTimeoutException | RedisConnectionFailureException | RedisSystemException | RedisException e) {
            log.warn("{}Redis 不可用，秒杀商品列表降级直查 DB：pageNum={}, pageSize={}",
                    LOG_PREFIX, pageNum, pageSize, e);
            return querySeckillProductsFromDb(dto, pageNum, pageSize);
        }
    }

    // 分页缓存：未命中时用分布式锁串行回源，空结果短缓存防穿透
    private PageVo<Product> getSeckillProductsWithCache(SelectProductDto dto, Integer pageNum, Integer pageSize) {
        String cacheKey = buildPageKey(pageNum, pageSize, dto.getCategoryId(), dto.getKeyword());
        String lockKey = cacheKey + ":lock";

        String json = stringRedisTemplate.opsForValue().get(cacheKey);
        if (json != null) {
            return json.isEmpty() ? new PageVo<>() : JSON.parseObject(json, PageVo.class);
        }

        RLock lock = redissonClient.getLock(lockKey);
        try {
            boolean locked = lock.tryLock(1, TimeUnit.SECONDS);

            if (!locked) {
                return retryCacheOrEmpty(cacheKey);
            }

            String retryJson = stringRedisTemplate.opsForValue().get(cacheKey);
            if (retryJson != null) {
                return retryJson.isEmpty() ? new PageVo<>() : JSON.parseObject(retryJson, PageVo.class);
            }

            PageVo<Product> pageVo = querySeckillProductsFromDb(dto, pageNum, pageSize);

            if (pageVo.getList() == null || pageVo.getList().isEmpty()) {
                cacheQuietly(cacheKey, "", NULL_CACHE_SECONDS, TimeUnit.SECONDS);
                return new PageVo<>();
            }

            long finalExpire = SECKILL_PRODUCT_PAGE_MINUTES + new Random().nextInt(3);
            cacheQuietly(cacheKey, JSON.toJSONString(pageVo), finalExpire, TimeUnit.MINUTES);
            return pageVo;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("{}获取分布式锁被中断", LOG_PREFIX, e);
            throw new BusinessException("查询秒杀商品列表异常");
        } finally {
            try {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            } catch (Exception e) {
                log.warn("{}释放列表缓存锁失败（Redis 可能不可用）：{}", LOG_PREFIX, e.getMessage());
            }
        }
    }

    private PageVo<Product> querySeckillProductsFromDb(SelectProductDto dto, Integer pageNum, Integer pageSize) {
        Page<Product> page = new Page<>(pageNum, pageSize);
        QueryWrapper<Product> queryWrapper = new QueryWrapper<>();

        queryWrapper.eq("is_seckill", SeckillFlag.YES.getCode())
                .eq("status", ProductShelfStatus.ON_SHELF.getCode())
                .le("seckill_start_time", LocalDateTime.now())
                .ge("seckill_end_time", LocalDateTime.now())
                .gt("seckill_stock", 0);
        if (dto.getCategoryId() != null) {
            queryWrapper.eq("category_id", dto.getCategoryId());
        }
        if (dto.getKeyword() != null && !dto.getKeyword().isBlank()) {
            queryWrapper.like("name", dto.getKeyword());
        }
        Page<Product> p = productService.page(page, queryWrapper);

        PageVo<Product> pageVo = new PageVo<>();
        pageVo.setList(p.getRecords());
        pageVo.setTotal(p.getTotal());
        pageVo.setPageNum(pageNum);
        pageVo.setPageSize(pageSize);
        return pageVo;
    }

    private void cacheQuietly(String key, String value, long timeout, TimeUnit unit) {
        try {
            stringRedisTemplate.opsForValue().set(key, value, timeout, unit);
        } catch (Exception e) {
            log.warn("{}列表缓存回填失败（Redis 可能不可用）：key={}, msg={}", LOG_PREFIX, key, e.getMessage());
        }
    }

    private PageVo<Product> retryCacheOrEmpty(String cacheKey) {
        try {
            Thread.sleep(100);
            String retryJson = stringRedisTemplate.opsForValue().get(cacheKey);
            if (retryJson != null && !retryJson.isEmpty()) {
                return JSON.parseObject(retryJson, PageVo.class);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("{}等待缓存重试被中断", LOG_PREFIX, e);
        }
       throw new BusinessException(SYSTEM_ERROR.getMessage());
    }

    @Override
    public Product getProductDetail(Long productId) {
        if (productId == null || productId <= 0) {
            log.warn("{}参数非法，productId={}", LOG_PREFIX, productId);
            throw new BusinessException("商品不存在");
        }

        String cacheKey = SECKILL_PRODUCT_DETAIL + productId;
        String lockKey = cacheKey + ":lock";

        String json = stringRedisTemplate.opsForValue().get(cacheKey);
        if (json != null) {
            if (json.isEmpty()) {
                return null;
            }
            Product product = JSON.parseObject(json, Product.class);

            product.setSeckillStock(syncRedisStock(productId));
            return product;
        }

        RLock lock = redissonClient.getLock(lockKey);
        try {
            boolean locked = lock.tryLock(1,  TimeUnit.SECONDS);
            if (!locked) {
                return retryCacheOrNull(cacheKey, productId);
            }

            String retryJson = stringRedisTemplate.opsForValue().get(cacheKey);
            if (retryJson != null) {
                if (retryJson.isEmpty()) {
                    return null;
                }
                Product product = JSON.parseObject(retryJson, Product.class);
                product.setSeckillStock(syncRedisStock(productId));
                return product;
            }

            Product product = productService.getById(productId);
            if (product == null || !SeckillFlag.YES.getCode().equals(product.getIsSeckill())) {
                log.warn("{}数据库无此秒杀商品，缓存空值防穿透，productId={}", LOG_PREFIX, productId);
                stringRedisTemplate.opsForValue().set(cacheKey, "", NULL_CACHE_SECONDS, TimeUnit.SECONDS);
                return null;
            }

            Product cacheProduct = new Product();
            BeanUtils.copyProperties(product, cacheProduct);
            if (product.getSeckillStock() != null) {
                cacheProduct.setStock(product.getSeckillStock());
            }
            cacheProduct.setSeckillStock(null);

            long expireMinute = SECKILL_PRODUCT_DETAIL_MINUTES + ThreadLocalRandom.current().nextInt(2);
            stringRedisTemplate.opsForValue().set(cacheKey, JSON.toJSONString(cacheProduct),
                    expireMinute, TimeUnit.MINUTES);

            product.setSeckillStock(syncRedisStock(productId));
            return product;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("{}获取分布式锁被中断，productId={}", LOG_PREFIX, productId, e);
            throw new BusinessException("查询商品详情异常");
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private Product retryCacheOrNull(String cacheKey, Long productId) {
        try {
            Thread.sleep(100);
            String retryJson = stringRedisTemplate.opsForValue().get(cacheKey);
            if (retryJson != null) {
                if (retryJson.isEmpty()) {
                    return null;
                }
                Product product = JSON.parseObject(retryJson, Product.class);
                product.setSeckillStock(syncRedisStock(productId));
                return product;
            }

            log.warn("{}抢锁失败且短等后仍未命中缓存，缓存可能正在重建，productId={}",
                    LOG_PREFIX, productId);
            throw new BusinessException("系统繁忙，请稍后重试");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("{}等待缓存重试被中断，productId={}", LOG_PREFIX, productId, e);
            throw new BusinessException("系统繁忙，请稍后重试");
        }
    }

    private int syncRedisStock(Long productId) {
        String stockKey = SECKILL_STOCK_KEY + productId;
        String stockStr = stringRedisTemplate.opsForValue().get(stockKey);
        if (stockStr != null) {
            try {
                return Integer.parseInt(stockStr);
            } catch (NumberFormatException e) {
                log.error("{}【严重】Redis库存格式异常，需人工介入！productId={}, stockStr={}",
                        LOG_PREFIX, productId, stockStr, e);
                throw new BusinessException("系统繁忙，请稍后重试");
            }
        }

        Product dbProduct = productMapper.selectById(productId);
        int dbStock = dbProduct == null || dbProduct.getSeckillStock() == null
                ? 0 : dbProduct.getSeckillStock();
        stringRedisTemplate.opsForValue().setIfAbsent(stockKey, String.valueOf(dbStock),
                SECKILL_STOCK_HOURS, TimeUnit.HOURS);
        log.info("{}Redis库存缺失，已从DB重建，productId={}, dbStock={}", LOG_PREFIX, productId, dbStock);
        return dbStock;
    }

    private void addProductDetailCache(Long id, Product product) {
        String detailCacheKey = SECKILL_PRODUCT_DETAIL + id;
        long expireMinute = SECKILL_PRODUCT_DETAIL_MINUTES + new Random().nextInt(2);

        Product cacheProduct = new Product();
        BeanUtils.copyProperties(product, cacheProduct);

        if (product.getSeckillStock() != null) {
            cacheProduct.setStock(product.getSeckillStock());
        }
        cacheProduct.setSeckillStock(null);

        stringRedisTemplate.opsForValue().set(detailCacheKey, JSON.toJSONString(cacheProduct),
                expireMinute, TimeUnit.MINUTES);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addProduct(AddSeckillProductDto dto) {
        log.info("{}新增秒杀商品，name={}", LOG_PREFIX, dto.getName());

        if (dto.getSeckillStock() == null || dto.getSeckillStock() < 0) {
            throw new BusinessException("秒杀库存不能为空且不能小于0");
        }

        validateSeckillBusinessRule(dto.getPrice(), dto.getSeckillPrice(),
                dto.getSeckillStartTime(), dto.getSeckillEndTime());

        Product product = new Product();

        product.setName(dto.getName());
        product.setDescription(dto.getDescription());
        product.setDetail(dto.getDetail());
        product.setImage(dto.getImage());
        product.setPrice(dto.getPrice());
        product.setSeckillPrice(dto.getSeckillPrice());
        product.setSeckillStock(dto.getSeckillStock());
        product.setSeckillStartTime(dto.getSeckillStartTime());
        product.setSeckillEndTime(dto.getSeckillEndTime());
        product.setCategoryId(dto.getCategoryId());

        product.setStock(0);
        product.setStatus(ProductShelfStatus.ON_SHELF.getCode());
        product.setSoldCount(0);
        product.setVersion(0);
        product.setIsSeckill(SeckillFlag.YES.getCode());

        try {
            productService.save(product);
        } catch (DuplicateKeyException e) {
            log.warn("{}并发插入重复商品名称，name={}", LOG_PREFIX, dto.getName());
            throw new BusinessException("商品已存在，请勿重复添加");
        }

        try {
            stringRedisTemplate.opsForValue().set(SECKILL_STOCK_KEY + product.getId(),
                    String.valueOf(dto.getSeckillStock()), SECKILL_STOCK_HOURS, TimeUnit.HOURS);
            log.info("{}新增秒杀商品已初始化Redis库存，productId={}, stock={}",
                    LOG_PREFIX, product.getId(), dto.getSeckillStock());
        } catch (Exception e) {
            log.error("{}新增秒杀商品初始化Redis库存失败（首次抢购时会从 DB 重建），productId={}",
                    LOG_PREFIX, product.getId(), e);
        }

        try {
            addProductDetailCache(product.getId(), product);
            clearProductListCache();
        } catch (Exception e) {
            log.error("{}新增秒杀商品后写缓存失败，productId={}",
                    LOG_PREFIX, product.getId(), e);
        }

        log.info("{}新增秒杀商品成功，productId={}, seckillPrice={}, seckillStock={}, 活动时间={} ~ {}",
                LOG_PREFIX, product.getId(), dto.getSeckillPrice(), dto.getSeckillStock(),
                dto.getSeckillStartTime(), dto.getSeckillEndTime());
    }

    @Override
    public void updateProduct(UpdateSeckillProductDto dto) {
        log.info("{}更新秒杀商品，productId={}", LOG_PREFIX, dto.getId());

        validateSeckillBusinessRule(dto.getPrice(), dto.getSeckillPrice(),
                dto.getSeckillStartTime(), dto.getSeckillEndTime());

        Product product = productService.getById(dto.getId());
        if (Objects.isNull(product)) {
            throw new BusinessException("商品不存在或已删除");
        }
        if (SeckillFlag.NO.getCode().equals(product.getIsSeckill())) {
            throw new BusinessException("该商品不是秒杀商品，不允许在此修改");
        }

        assertNotInSeckillActivity(product, "修改商品信息");

        Integer dbVersion = product.getVersion();
        Integer dbStatus = product.getStatus();
        Integer dbSeckillStock = product.getSeckillStock();

        product.setName(dto.getName());
        product.setDescription(dto.getDescription());
        product.setDetail(dto.getDetail());
        product.setImage(dto.getImage());
        product.setPrice(dto.getPrice());
        product.setSeckillPrice(dto.getSeckillPrice());
        product.setSeckillStartTime(dto.getSeckillStartTime());
        product.setSeckillEndTime(dto.getSeckillEndTime());
        product.setCategoryId(dto.getCategoryId());

        boolean stockChanged = false;
        if (dto.getSeckillStock() != null) {
            product.setSeckillStock(dto.getSeckillStock());
            stockChanged = true;
        }

        product.setStatus(dbStatus);

        product.setVersion(dto.getVersion() != null ? dto.getVersion() : dbVersion);

        int rows = productMapper.updateProductWithOptimisticLock(product);
        if (rows == 0) {
            log.warn("{}乐观锁冲突，更新秒杀商品失败，productId={}, version={}",
                    LOG_PREFIX, dto.getId(), product.getVersion());
            throw new BusinessException("商品已被其他管理员修改，请刷新页面后重试");
        }

        if (stockChanged) {
            try {
                stringRedisTemplate.opsForValue().set(
                        SECKILL_STOCK_KEY + product.getId(),
                        String.valueOf(product.getSeckillStock()),
                        SECKILL_STOCK_HOURS, TimeUnit.HOURS);
                log.info("{}同步Redis秒杀库存，productId={}, stock={}",
                        LOG_PREFIX, product.getId(), product.getSeckillStock());
            } catch (Exception e) {
                log.error("{}同步Redis秒杀库存失败，productId={}, stock={}",
                        LOG_PREFIX, product.getId(), product.getSeckillStock(), e);
            }

            try {
                addProductDetailCache(product.getId(), product);
                clearProductListCache();
            } catch (Exception e) {
                log.error("{}新增秒杀商品后清缓存失败，productId={}",
                        LOG_PREFIX, product.getId(), e);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteProduct(Long id) {
        log.info("{}删除秒杀商品，productId={}", LOG_PREFIX, id);

        if (id == null || id <= 0) {
            throw new BusinessException("商品ID不存在或非法");
        }

        Product product = productService.getById(id);
        if (product == null) {
            throw new BusinessException("商品不存在或已删除");
        }
        if (SeckillFlag.NO.getCode().equals(product.getIsSeckill())) {
            throw new BusinessException("普通商品不允许在此删除");
        }

        assertNotInSeckillActivity(product, "删除");

        productOperateGuard.assertReleasable(id, "删除");

        UpdateWrapper<Product> updateWrapper = new UpdateWrapper<>();
        updateWrapper.eq("id", id);
        updateWrapper.eq("deleted", 0);
        updateWrapper.set("deleted", 1);

        boolean updated = productService.update(null, updateWrapper);
        if (!updated) {
            throw new BusinessException("商品已被删除，请勿重复操作");
        }

        try {
            clearProductDetailCache(id);
            clearSeckillStockCache(id);
            clearProductListCache();
        } catch (Exception e) {
            log.error("{}删除秒杀商品后清缓存失败，productId={}", LOG_PREFIX, id, e);
        }

        try {
            cleanCartByProduct(id);
        } catch (Exception e) {
            log.error("{}删除秒杀商品后清购物车失败，productId={}", LOG_PREFIX, id, e);
        }

        log.info("{}秒杀商品已逻辑删除，productId={}", LOG_PREFIX, id);
    }

    @Override
    public void updateStatus(Long id, Integer status) {
        log.info("{}上下架秒杀商品，productId={}, status={}", LOG_PREFIX, id, status);

        if (status == null || !ProductShelfStatus.isValid(status)) {
            throw new BusinessException("商品状态不合法");
        }
        if (id == null || id <= 0) {
            throw new BusinessException("商品ID不合法");
        }

        Product product = productService.getById(id);
        if (product == null) {
            throw new BusinessException("商品不存在");
        }
        if (SeckillFlag.NO.getCode().equals(product.getIsSeckill())) {
            throw new BusinessException("普通商品不允许在此修改");
        }
        if (status.equals(product.getStatus())) {
            throw new BusinessException("商品状态无需变化");
        }

        assertNotInSeckillActivity(product, "上下架");

        if (status.equals(ProductShelfStatus.OFF_SHELF.getCode())) {
            productOperateGuard.assertReleasable(id, "下架");
        }

        UpdateWrapper<Product> updateWrapper = new UpdateWrapper<>();
        updateWrapper.eq("id", id)
                .eq("version", product.getVersion())
                .set("status", status)
                .set("version", product.getVersion() + 1)
                .set("update_time", LocalDateTime.now());

        boolean success = productService.update(updateWrapper);
        if (!success) {
            log.warn("{}乐观锁冲突，更新秒杀商品状态失败，productId={}", LOG_PREFIX, id);
            throw new BusinessException("商品状态已被其他管理员修改，请刷新后重试");
        }

        if (ProductShelfStatus.ON_SHELF.getCode().equals(status)) {
            try {
                clearProductListCache();
            } catch (Exception e) {
                log.error("{}上架秒杀商品后刷缓存失败，productId={}", LOG_PREFIX, id, e);
            }
        } else {
            try {
                clearProductDetailCache(id);
                clearSeckillStockCache(id);
                clearProductListCache();
            } catch (Exception e) {
                log.error("{}下架秒杀商品后清缓存失败，productId={}", LOG_PREFIX, id, e);
            }

            try {
                cleanCartByProduct(id);
            } catch (Exception e) {
                log.error("{}下架秒杀商品后清购物车失败，productId={}", LOG_PREFIX, id, e);
            }
        }
        log.info("{}秒杀商品状态更新成功，productId={}, status={}", LOG_PREFIX, id, status);
    }

    @Override
    public void rollbackRedisStock(Long productId, Integer quantity) {
        seckillOrderTxService.rollbackRedisStock(productId, quantity);
    }

    @Override
    public void preheatAllSeckillCache() {
        long start = System.currentTimeMillis();
        log.info("{}====== 开始秒杀缓存预热 ======", LOG_PREFIX);

        QueryWrapper<Product> wrapper = new QueryWrapper<>();
        wrapper.eq("is_seckill", SeckillFlag.YES.getCode())
                .eq("status", ProductShelfStatus.ON_SHELF.getCode())
                .le("seckill_start_time", LocalDateTime.now())
                .ge("seckill_end_time", LocalDateTime.now())
                .gt("seckill_stock", 0);

        List<Product> productList = productService.list(wrapper);

        Set<Long> validIds = new HashSet<>();
        int successCount = 0;
        int failCount = 0;

        for (Product product : productList) {
            Long productId = product.getId();

            validIds.add(productId);
            try {
                addProductDetailCache(productId, product);

                stringRedisTemplate.opsForValue().setIfAbsent(
                        SECKILL_STOCK_KEY + productId,
                        String.valueOf(product.getSeckillStock()),
                        SECKILL_STOCK_HOURS, TimeUnit.HOURS);

                successCount++;
            } catch (Exception e) {
                failCount++;
                log.error("{}商品预热失败，productId={}", LOG_PREFIX, productId, e);
            }
        }

        int cleanedCount = cleanStaleStockKeys(validIds);

        try {
            SelectProductDto dto = new SelectProductDto();
            dto.setPageNum(1);
            dto.setPageSize(SeckillConstants.DEFAULT_PAGE_SIZE);
            getSeckillProducts(dto);
        } catch (Exception e) {
            failCount++;
            log.error("{}列表首页缓存预热失败", LOG_PREFIX, e);
        }

        log.info("{}====== 秒杀缓存预热完成 ====== 有效商品={}，成功={}，失败={}，清理陈旧Key={}，耗时={}ms",
                LOG_PREFIX, validIds.size(), successCount, failCount, cleanedCount,
                System.currentTimeMillis() - start);
    }

    private int cleanStaleStockKeys(Set<Long> validIds) {
        Set<String> stockKeys = scanKeys(SECKILL_STOCK_KEY + "*");
        if (CollectionUtils.isEmpty(stockKeys)) {
            return 0;
        }

        Set<String> staleKeys = new HashSet<>();
        for (String key : stockKeys) {
            String idPart = key.substring(key.lastIndexOf(':') + 1);
            Long productId;
            try {
                productId = Long.parseLong(idPart);
            } catch (NumberFormatException e) {
                log.warn("{}发现结构异常的库存Key，一并清理，key={}", LOG_PREFIX, key);
                staleKeys.add(key);
                continue;
            }
            if (!validIds.contains(productId)) {
                staleKeys.add(key);
            }
        }

        if (staleKeys.isEmpty()) {
            return 0;
        }
        try {
            stringRedisTemplate.delete(staleKeys);
            log.info("{}清理陈旧库存Key完成，count={}, keys={}", LOG_PREFIX, staleKeys.size(), staleKeys);
            return staleKeys.size();
        } catch (Exception e) {
            log.error("{}清理陈旧库存Key失败，待下次预热重试，count={}",
                    LOG_PREFIX, staleKeys.size(), e);
            return 0;
        }
    }

    private void assertNotInSeckillActivity(Product product, String action) {
        LocalDateTime start = product.getSeckillStartTime();
        LocalDateTime end = product.getSeckillEndTime();
        if (start == null || end == null) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();

        if (!start.isAfter(now) && !end.isBefore(now)) {
            log.warn("{}商品正处于秒杀活动期内，拒绝{}，productId={}, 活动时间={} ~ {}",
                    LOG_PREFIX, action, product.getId(), start, end);
            throw new BusinessException("该商品正在秒杀活动进行中（"
                    + start.toLocalDate() + " ~ " + end.toLocalDate()
                    + "），活动期间不允许" + action + "，请等活动结束后再操作");
        }
    }

    private void validateSeckillProduct(Product product) {
        if (product == null || !SeckillFlag.YES.getCode().equals(product.getIsSeckill())) {
            throw new BusinessException("商品不存在或非秒杀商品");
        }
        if (!ProductShelfStatus.ON_SHELF.getCode().equals(product.getStatus())) {
            throw new BusinessException("商品已下架");
        }
        if (product.getSeckillStartTime() == null || product.getSeckillEndTime() == null) {
            log.warn("{}秒杀商品时间配置异常，productId={}", LOG_PREFIX, product.getId());
            throw new BusinessException("秒杀商品时间配置异常");
        }
        if (product.getSeckillStartTime().isAfter(LocalDateTime.now())
                || product.getSeckillEndTime().isBefore(LocalDateTime.now())) {
            throw new BusinessException("秒杀时间不在有效期内");
        }
    }

    private void validateSeckillBusinessRule(BigDecimal price, BigDecimal seckillPrice,
                                             LocalDateTime startTime, LocalDateTime endTime) {
        if (price == null || seckillPrice == null) {
            throw new BusinessException("商品原价与秒杀价不能为空");
        }
        if (startTime == null || endTime == null) {
            throw new BusinessException("秒杀开始时间与结束时间不能为空");
        }
        if (seckillPrice.compareTo(price) > 0) {
            throw new BusinessException("秒杀价不能高于商品原价");
        }
        if (!endTime.isAfter(startTime)) {
            throw new BusinessException("秒杀结束时间必须晚于开始时间");
        }
    }

    // Redis Lua 原子预扣，库存不足时释放门闩并抛业务异常
    private void deductStock(Long productId, Long userId) {
        Long remain = executeDecr(productId);
        if (remain != null && remain == STOCK_KEY_MISSING) {
            reinitStockFromDb(productId);
            remain = executeDecr(productId);
        }
        if (remain == null || remain < 0) {
            releasePurchaseGate(userId, productId);
            throw new BusinessException("库存不足");
        }
    }

    private Long executeDecr(Long productId) {
        return stringRedisTemplate.execute(stockDecrScript,
                Collections.singletonList(SECKILL_STOCK_KEY + productId),
                String.valueOf(SeckillConstants.SECKILL_ORDER_QUANTITY));
    }

    private void reinitStockFromDb(Long productId) {
        Product product = productMapper.selectById(productId);
        int dbStock = product == null || product.getSeckillStock() == null
                ? 0 : product.getSeckillStock();
        stringRedisTemplate.opsForValue().setIfAbsent(SECKILL_STOCK_KEY + productId,
                String.valueOf(dbStock), SECKILL_STOCK_HOURS, TimeUnit.HOURS);
        log.info("{}Redis库存缺失，已从DB重建，productId={}, dbStock={}", LOG_PREFIX, productId, dbStock);
    }

    private String generateRequestId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    // 先写“排队中”占位，消费者完成后覆盖为成功/失败
    private void saveWaitingResult(String requestId) {
        String resultKey = SECKILL_RESULT + ":" + requestId;
        stringRedisTemplate.opsForValue().set(resultKey,
                JSON.toJSONString(SeckillResultVo.waiting()), SECKILL_RESULT_MINUTES, TimeUnit.MINUTES);
    }

    private void cleanCartByProduct(Long productId) {
        cartMapper.deleteByProductId(productId);
        String field = String.valueOf(productId);
        Set<String> cartKeys = scanKeys(CART_KEY_PREFIX + "*");
        if (cartKeys != null && !cartKeys.isEmpty()) {
            for (String cartKey : cartKeys) {
                redisTemplate.opsForHash().delete(cartKey, field);
            }
        }
    }

    private Set<String> scanKeys(String pattern) {
        Set<String> keys = new HashSet<>();
        ScanOptions options = ScanOptions.scanOptions()
                .match(pattern)
                .count(100)
                .build();
        try (Cursor<String> cursor = stringRedisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                keys.add(cursor.next());
            }
        }
        return keys;
    }

    private void clearProductListCache() {
        String pattern = SECKILL_PRODUCT_PAGE + "*";
        ScanOptions options = ScanOptions.scanOptions()
                .match(pattern)
                .count(100)
                .build();

        List<String> batch = new ArrayList<>(1000);
        long totalDeleted = 0;

        try (Cursor<String> cursor = stringRedisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() >= 1000) {
                    stringRedisTemplate.delete(batch);
                    totalDeleted += batch.size();
                    batch.clear();
                }
            }
        }

        if (!batch.isEmpty()) {
            stringRedisTemplate.delete(batch);
            totalDeleted += batch.size();
        }

        log.info("{}删除秒杀商品分页缓存，pattern={}, count={}", LOG_PREFIX, pattern, totalDeleted);
    }

    private void clearProductDetailCache(Long id) {
        stringRedisTemplate.delete(SECKILL_PRODUCT_DETAIL + id);
    }

    private void clearSeckillStockCache(Long id) {
        stringRedisTemplate.delete(SECKILL_STOCK_KEY + id);
    }

    private String buildPageKey(Integer pageNum, Integer pageSize, Long categoryId, String keyword) {
        StringBuilder sb = new StringBuilder(SECKILL_PRODUCT_PAGE);
        sb.append(":").append(pageNum).append(":").append(pageSize);
        sb.append(":").append(categoryId != null ? categoryId : "0");
        String kw = (keyword == null ? "" : keyword.trim());
        sb.append(":").append(kw.isEmpty() ? "0" : Integer.toHexString(kw.hashCode()));
        return sb.toString();
    }
}
