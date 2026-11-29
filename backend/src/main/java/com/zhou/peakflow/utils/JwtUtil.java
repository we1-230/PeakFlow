package com.zhou.peakflow.utils;

import com.zhou.peakflow.exception.BusinessException;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.security.Key;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static com.zhou.peakflow.constant.RedisKeyConstant.LOGIN_USER;
import static com.zhou.peakflow.constant.RedisKeyConstant.TOKEN_BLACKLIST;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtUtil {
    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private Long expiration;

    @Value("${jwt.token-prefix}")
    private String tokenPrefix;

    private final RedisTemplate<String, Object> redisTemplate;

    private static final long TOKEN_REFRESH_THRESHOLD_SECONDS = 30 * 60;

    private static final long REFRESH_TOKEN_DAYS = 7;

    private static final AtomicLong DEGRADE_COUNT = new AtomicLong();

    private static volatile long lastLogAt = 0;

    private Key getSigningKey() {
        byte[] keyBytes = secret.getBytes();
        return Keys.hmacShaKeyFor(keyBytes);
    }

    public String generateToken(Long userId, String username, List<String> permissions) {
        log.debug("生成Token：userId={}, username={}, permissions={}", userId, username, permissions);

        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("username", username);
        claims.put("role", permissions);
        claims.put("tokenType", "access");

        claims.put("jti", UUID.randomUUID().toString());

        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + expiration * 1000);

        String token = Jwts.builder()
                .setClaims(claims)
                .setSubject(username)
                .setIssuedAt(now)
                .setExpiration(expiryDate)
                .signWith(getSigningKey(), SignatureAlgorithm.HS256)
                .compact();

        log.debug("Token生成成功，expiresAt={}", expiryDate);
        return token;
    }

    @SuppressWarnings("unchecked")
    public List<String> getPermissionsFromToken(String token) {
        Claims claims = parseToken(token);
        Object role = claims.get("role");
        if (role instanceof List<?>) {
            return ((List<?>) role).stream().map(String::valueOf).collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    public String generateRefreshToken(Long userId) {
        log.debug("生成刷新Token：userId={}", userId);

        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("tokenType", "refresh");
        claims.put("jti", UUID.randomUUID().toString());

        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + REFRESH_TOKEN_DAYS * 24 * 60 * 60 * 1000);

        String token = Jwts.builder()
                .setClaims(claims)
                .setSubject(String.valueOf(userId))
                .setIssuedAt(now)
                .setExpiration(expiryDate)
                .signWith(getSigningKey(), SignatureAlgorithm.HS256)
                .compact();

        log.debug("刷新Token生成成功，expiresAt={}", expiryDate);
        return token;
    }

    public Claims parseToken(String token) {
        log.debug("解析Token，token={}", DesensitizationUtil.maskToken(token));

        token = removeTokenPrefix(token);

        try {
            Claims claims = Jwts.parserBuilder()
                    .setSigningKey(getSigningKey())
                    .build()
                    .parseClaimsJws(token)
                    .getBody();

            Boolean isBlacklisted = false;
            try {
                isBlacklisted = redisTemplate.hasKey(TOKEN_BLACKLIST + token);
            } catch (org.springframework.dao.DataAccessException e) {
                    log.warn("Redis 不可用，鉴权降级放行中；累计降级次数={}", e);
            }

            boolean redisAvailable = true;
            Boolean isLogin=false;

            try {
                String tokenUsername = claims.get("username", String.class);
                isLogin = redisTemplate.hasKey(LOGIN_USER + ":" + tokenUsername);
            } catch (org.springframework.dao.DataAccessException e) {
                log.error("redis连接异常，鉴权降级放行", e);
                redisAvailable = false;
            }

            if (redisAvailable) {
                if (!Boolean.TRUE.equals(isLogin)) {
                    throw new BusinessException("请重新登录");
                }
            }

            if (Boolean.TRUE.equals(isBlacklisted)) {
                log.warn("Token在黑名单中，已失效");
                throw new BusinessException("token已失效，请重新登录");
            }

            log.debug("Token解析成功，subject={}", claims.getSubject());
            return claims;
        } catch (ExpiredJwtException e) {
            log.warn("Token已过期");
            throw new BusinessException("token已过期");
        } catch (JwtException e) {
            log.warn("Token无效：{}", e.getMessage());
            throw new BusinessException("token无效");
        }
    }

    public String getUsernameFromToken(String token) {
        Claims claims = parseToken(token);
        String username = claims.get("username", String.class);
        log.debug("从Token获取用户名：{}", username);
        return username;
    }

    public Long getUserIdFromToken(String token) {
        Claims claims = parseToken(token);
        Long userId = claims.get("userId", Long.class);
        log.debug("从Token获取用户ID：{}", userId);
        return userId;
    }

    public boolean validateToken(String token) {
        parseToken(token);
        return true;
    }

    public long getRemainingTime(String token) {
        try {
            Claims claims = parseToken(token);
            Date expiration = claims.getExpiration();
            long remaining = expiration.getTime() - System.currentTimeMillis();
            long remainingSeconds = remaining > 0 ? remaining / 1000 : 0;
            log.debug("Token剩余有效时间：{}秒", remainingSeconds);
            return remainingSeconds;
        } catch (Exception e) {
            return 0;
        }
    }

    public boolean needRefresh(String token) {
        long remaining = getRemainingTime(token);
        boolean needRefresh = remaining < TOKEN_REFRESH_THRESHOLD_SECONDS;
        if (needRefresh) {
            log.debug("Token需要续期，剩余时间={}秒", remaining);
        }
        return needRefresh;
    }

    public void addToBlacklist(String token) {
        token = removeTokenPrefix(token);
        long time = this.getRemainingTime(token);
        if (time > 0) {
            redisTemplate.opsForValue().set(TOKEN_BLACKLIST + token, "", time, TimeUnit.SECONDS);
            log.info("Token已加入黑名单，有效时间={}秒", time);
        } else {
            log.debug("Token已过期，无需加入黑名单");
        }
    }

    public String removeTokenPrefix(String token) {
        if (token == null || !token.startsWith(tokenPrefix)) {
            return token;
        }

        return token.substring(tokenPrefix.length()).trim();
    }
}
