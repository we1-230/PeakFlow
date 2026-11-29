package com.zhou.peakflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.zhou.peakflow.enums.UserAccountStatus;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhou.peakflow.dto.user.AdminUserPageDto;
import com.zhou.peakflow.dto.user.UpdateUserPasswordDto;
import com.zhou.peakflow.utils.RedisUtils;
import com.zhou.peakflow.vo.PageVo;
import io.lettuce.core.RedisCommandTimeoutException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.*;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.util.StringUtils;
import com.zhou.peakflow.enums.ResultCode;
import com.zhou.peakflow.enums.UserAccountStatus;
import org.springframework.web.multipart.MultipartFile;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.zhou.peakflow.dto.auth.LoginDto;
import com.zhou.peakflow.dto.auth.LoginResponseDto;
import com.zhou.peakflow.dto.auth.RegisterDto;
import com.zhou.peakflow.dto.auth.UserInfoDto;
import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.mapper.UserMapper;
import com.zhou.peakflow.pojo.User;
import com.zhou.peakflow.service.UserService;
import com.zhou.peakflow.utils.AliOssUtil;
import com.zhou.peakflow.utils.ImageCompressor;
import com.zhou.peakflow.utils.JwtUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.data.redis.core.RedisTemplate;

import static com.zhou.peakflow.constant.CacheExpireConstants.*;
import static com.zhou.peakflow.constant.RedisKeyConstant.*;
import static com.zhou.peakflow.constant.RegularPatterns.NICKNAME;
import static com.zhou.peakflow.constant.RegularPatterns.USERNAME;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {
    private final ThreadPoolTaskExecutor asyncExecutor;

    private final UserMapper userMapper;

    private final PasswordEncoder passwordEncoder;

    private final AliOssUtil aliOssUtil;

    private final JwtUtil jwtUtil;

    private final AuthenticationManager authenticationManager;

    private final RedisTemplate<String, Object> redisTemplate;

    private static final int MAX_AVATAR_SIZE = 5 * 1024 * 1024;

    private static final int MAX_FAIL_COUNT = 5;

    private static final int NOT_TEMP_PASSWORD = 0;

    private static final int DEFAULT_USER_STATUS = 1;

    private static final String CHAR_POOL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private static final List<String> ALLOWED_IMAGE_TYPES = Arrays.asList("jpg", "jpeg", "png");

    public static final String LOGIN_USER_PERMS = "user:perms:";

    private static final java.util.concurrent.ConcurrentHashMap<String, Map<String, Object>> LOCAL_LOGIN_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final RedisUtils redisUtils;

    private boolean isValidImageType(String filename) {
        if (filename == null || !filename.contains(".")) {
            return false;
        }
        String ext = filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
        return ALLOWED_IMAGE_TYPES.contains(ext);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public LoginResponseDto register(RegisterDto registerDto) {
        log.info("开始注册用户：username={}, email={}", registerDto.getUsername(), registerDto.getEmail());

        try {
            long usernameCount = userMapper.countByUsername(registerDto.getUsername());
            if (usernameCount > 0) {
                throw new BusinessException("用户名已存在");
            }

            long emailCount = userMapper.countByEmail(registerDto.getEmail());
            if (emailCount > 0) {
                throw new BusinessException("邮箱已被注册");
            }

            User user = new User();
            BeanUtils.copyProperties(registerDto, user);

            user.setPassword(passwordEncoder.encode(registerDto.getPassword()));

            user.setNickname(registerDto.getNickname() != null ? registerDto.getNickname() : registerDto.getUsername());
            user.setStatus(DEFAULT_USER_STATUS);
            user.setIsTempPassword(NOT_TEMP_PASSWORD);

            userMapper.customInsert(user);

            userMapper.userRole(user.getUsername());

            List<String> permissionsList = userMapper.selectPermissionsByUsername(user.getUsername());

            String token = jwtUtil.generateToken(user.getId(), user.getUsername(), permissionsList);

            return new LoginResponseDto(token, user);
        } catch (DuplicateKeyException e) {
            log.warn("注册并发冲突：username={}", registerDto.getUsername());
            throw new BusinessException("用户名或邮箱已被注册，请刷新后重试");
        }
    }

    @Override
    public LoginResponseDto login(LoginDto loginDto, String ip) {
        log.info("开始登录：account={}, ip={}", loginDto.getAccount(), ip);

        checkAccountLocked(loginDto.getAccount());

        String failKey = LOGIN_FAIL + loginDto.getAccount();

        Object obj = redisTemplate.opsForValue().get(failKey);
        int failCount = 0;
        if(obj != null){
            failCount = Integer.parseInt(obj.toString());
        }

        if(failCount >= 2){
            if(loginDto.getCaptchaUuid() == null || loginDto.getCaptchaCode() == null){
                log.warn("验证码未输入，account={}, ip={}", loginDto.getAccount(), ip);
                throw new BusinessException("请输入图形验证码");
            }
            String captchaKey = "captcha:" + loginDto.getCaptchaUuid();
            String realCode = redisUtils.get(captchaKey);

            redisUtils.delete(captchaKey);

            if(realCode == null || !realCode.equalsIgnoreCase(loginDto.getCaptchaCode())){
                log.warn("验证码错误，account={}, ip={}", loginDto.getAccount(), ip);
                throw new BusinessException("验证码错误");
            }
        }

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(
                            loginDto.getAccount(),
                            loginDto.getPassword()
                    )
            );
            log.debug("认证成功，account={}", loginDto.getAccount());
        }     catch (InternalAuthenticationServiceException e) {
        Throwable cause = e.getCause();
        if (cause instanceof BusinessException be) {
            throw be;
        }
        log.error("认证内部未知异常，account={}", loginDto.getAccount(), e);
        throw e;
    } catch (BadCredentialsException e) {
            log.warn("登录失败：密码错误，account={}, ip={}", loginDto.getAccount(), ip);

            recordLoginFail(loginDto.getAccount());
            throw new BusinessException(ResultCode.USER_PASSWORD_ERROR);
        }

    UserDetails userDetails = (UserDetails) authentication.getPrincipal();

        User user = userMapper.selectByUsername(userDetails.getUsername());

        if (user == null) {
            log.warn("登录异常：认证通过但用户不存在，username={}", userDetails.getUsername());
            throw new BusinessException("用户不存在");
        }

        log.info("认证成功：userId={}, username={}", user.getId(), user.getUsername());

        clearLoginFail(loginDto.getAccount());

        userMapper.updateLastLogin(user.getId(), ip);

        Collection<? extends GrantedAuthority> authorities = userDetails.getAuthorities();
        List<String> permissionsList = authorities.stream()
                .map(GrantedAuthority::getAuthority)
                .toList();

        Map<String, Object> cacheData = new HashMap<>();
        cacheData.put("status", user.getStatus());
        cacheData.put("permissions", permissionsList);

        try {
            redisTemplate.opsForValue().set(
                    LOGIN_USER + ":" + user.getUsername(),
                    cacheData,
                    LOGIN_USER_HOURS,
                    TimeUnit.HOURS);
        } catch (RedisConnectionFailureException | RedisCommandTimeoutException e) {
            log.error("Redis写入登录缓存失败，降级：无法支持管理员强制下线", e);
            sendAlertNotification("Redis 写入失败，管理员暂时无法强制下线", user.getUsername());
        }

        String token = jwtUtil.generateToken(user.getId(), user.getUsername(), permissionsList);
        LoginResponseDto loginResponseDto = new LoginResponseDto(token, user);

        final Long userId = user.getId();
        final String username = user.getUsername();
        CompletableFuture.runAsync(() -> {
            try {
                userMapper.insertLoginLog(userId, username, ip);
            } catch (Exception e) {
                log.error("登录日志记录失败（不影响登录），userId={}, error={}", userId, e.getMessage());
            }
        }, asyncExecutor);

        return loginResponseDto;
    }

    private void sendAlertNotification(String message, String username) {
        log.error("【告警】{}，username={}", message, username);
    }

    @Override
    public void logout(String token) {
        String username = jwtUtil.getUsernameFromToken(token);

        jwtUtil.addToBlacklist(token);

        try {
            redisTemplate.delete(LOGIN_USER + ":" + username);
        } catch (RedisConnectionFailureException | RedisCommandTimeoutException e) {
            log.error("登出时删除Redis登录缓存失败，降级处理，用户token已加入黑名单，登出有效", e);
        }
        log.info("用户登出成功，username={}", username);
    }
    @Override
    public LoginResponseDto refreshToken(String token) {
        log.info("开始刷新Token");

        token = jwtUtil.removeTokenPrefix(token);

        try {
            String username = jwtUtil.getUsernameFromToken(token);

            jwtUtil.addToBlacklist(token);
            log.debug("旧Token已加入黑名单: {}", username);

            User user = userMapper.selectByUsername(username);
            if (user == null) {
                throw new BusinessException("用户不存在");
            }

            List<String> permissionsList = userMapper.selectPermissionsByUsername(user.getUsername());

            String newToken = jwtUtil.generateToken(user.getId(), user.getUsername(), permissionsList);

            Map<String, Object> cacheData = new HashMap<>();
            cacheData.put("status", user.getStatus());
            cacheData.put("permissions", permissionsList);
            try {
                redisTemplate.opsForValue().set(LOGIN_USER + ":" + username, cacheData, LOGIN_USER_HOURS, TimeUnit.HOURS);
            } catch (RedisConnectionFailureException | RedisCommandTimeoutException e) {
                log.error("刷新token时更新Redis登录缓存失败", e);

                throw new BusinessException("令牌刷新失败，系统异常，请稍后重试");
            }
            log.info("刷新Token成功，username={}", username);
            return new LoginResponseDto(newToken, user);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("刷新Token异常", e);
            throw new BusinessException("刷新Token失败");
        }
    }

    @Override
    public UserInfoDto getUserInfo(Long userId) {
        log.debug("获取用户信息，userId={}", userId);

        User user = userMapper.selectById(userId);
        if (user == null) {
            log.warn("获取用户信息失败：用户不存在，userId={}", userId);
            throw new BusinessException("用户不存在");
        }

        UserInfoDto userInfoDto = new UserInfoDto();
        BeanUtils.copyProperties(user, userInfoDto);

        log.debug("获取用户信息成功，userId={}, username={}", userId, user.getUsername());
        return userInfoDto;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean changePassword(String username, String oldPassword, String newPassword) {
        log.info("开始修改密码，username={}", username);

        User user = userMapper.selectByUsername(username);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }

        boolean matchResult = passwordEncoder.matches(oldPassword, user.getPassword());
        if (!matchResult) {
            throw new BusinessException("原密码错误");
        }

        String encodedNewPassword = passwordEncoder.encode(newPassword);

        int rows = userMapper.updatePasswordWithCas(
                user.getId(),
                encodedNewPassword,
                user.getPassword()
        );

        if (rows == 0) {
            log.warn("【并发冲突】修改密码失败，密码已被其他操作修改，username={}", username);
            throw new BusinessException("密码修改失败，请刷新后重试");
        }

        log.info("修改密码成功，username={}", username);
        return true;
    }

    @Override

    public String changAvatar(String token, MultipartFile file) {
        log.info("开始修改头像，文件大小={} bytes", file.getSize());

        String username = jwtUtil.getUsernameFromToken(token);
        log.debug("修改头像，username={}", username);

        String originFilename = file.getOriginalFilename();
        if (originFilename == null || !isValidImageType(originFilename)) {
            log.warn("头像修改失败：文件名缺失或类型不支持，filename={}", originFilename);
            throw new BusinessException("仅支持jpg/jpeg/png格式的头像文件");
        }
        String ext = originFilename.substring(originFilename.lastIndexOf(".") + 1).toLowerCase();

        long fileSize = file.getSize();
        if (fileSize > MAX_AVATAR_SIZE) {
            log.warn("头像修改失败：文件大小超限，size={} bytes", fileSize);
            throw new BusinessException("文件大小不能超过5MB");
        }

        byte[] rawBytes;
        try {
            rawBytes = file.getBytes();
        } catch (IOException e) {
            log.error("头像修改失败：文件读取异常", e);
            throw new BusinessException("文件读取失败");
        }

        try {
            if (ImageIO.read(new ByteArrayInputStream(rawBytes)) == null) {
                log.warn("头像修改失败：文件内容不是有效图片，filename={}", originFilename);
                throw new BusinessException("文件内容不是有效图片，请上传真实图片");
            }
        } catch (IOException e) {
            log.warn("头像修改失败：图片解码异常，filename={}", originFilename, e);
            throw new BusinessException("文件内容不是有效图片，请上传真实图片");
        }

        ImageCompressor.Result compressed =
                ImageCompressor.compress(rawBytes, "." + ext, ImageCompressor.MAX_EDGE_AVATAR);

        String finalExt = compressed.changed
                ? compressed.extension.substring(1)
                : ext;

        String filename = UUID.randomUUID().toString().replace("-", "") + "." + finalExt;

        log.info("头像处理：原始 {} bytes → 上传 {} bytes，changed={}，尺寸={}x{}",
                rawBytes.length, compressed.bytes.length, compressed.changed,
                compressed.width, compressed.height);

        String url;
        try (InputStream in = new ByteArrayInputStream(compressed.bytes)) {
            url = aliOssUtil.uploadFile(filename, in);
            log.debug("文件上传OSS成功，url={}", url);
        } catch (Exception e) {
            log.error("头像修改失败：文件上传异常", e);
            throw new BusinessException("文件上传失败");
        }

        userMapper.updateAvatarByUsername(url, username);

        log.info("头像修改成功，username={}, url={}", username, url);
        return url;
    }

    @Override
    public boolean changeNickname(String token, String nickname) {
        log.info("开始修改昵称，nickname={}", nickname);

        if (!nickname.matches( NICKNAME)) {
            log.warn("修改昵称失败：昵称格式不正确，nickname={}", nickname);
            throw new BusinessException("昵称格式不正确");
        }

        String username = jwtUtil.getUsernameFromToken(token);
        log.debug("修改昵称，username={}", username);

        userMapper.updateNicknameByUsername(nickname, username);

        log.info("昵称修改成功，username={}, nickname={}", username, nickname);

        return true;
    }

    @Override
    public PageVo<User> listUsers(AdminUserPageDto adminUserPageDto) {
        log.info("开始分页查询用户列表，pageNum={}, pageSize={}, username={}, status={}",
                adminUserPageDto.getPageNum(),
                adminUserPageDto.getPageSize(),
                adminUserPageDto.getUsername(),
                adminUserPageDto.getStatus());

        int pageNum = adminUserPageDto.getPageNum();
        int pageSize = adminUserPageDto.getPageSize();
        Page<User> page = new Page<>(pageNum, pageSize);

        QueryWrapper<User> wrapper = new QueryWrapper<>();

        String username = adminUserPageDto.getUsername();
        if (StringUtils.hasText(username)) {
            if (!username.matches(USERNAME)) {
                log.warn("查询用户列表失败：用户名格式不正确，username={}", username);
                throw new BusinessException("查询用户名格式只能包括字母数字下划线，一到二十位");
            }
            wrapper.likeRight("username", username);
            log.debug("添加用户名模糊查询条件：username like '{}%'", username);
        }

        Integer status = adminUserPageDto.getStatus();
        if (status != null) {
            if (status != 0 && status != 1) {
                log.warn("查询用户列表失败：状态值无效，status={}", status);
                throw new BusinessException("用户状态只能为0或1");
            }
            wrapper.eq("status", status);
            log.debug("添加状态查询条件：status={}", status);
        }

        Page<User> p = this.page(page, wrapper);

        log.info("查询用户列表成功，返回{}条记录，总记录数{}",
                p.getRecords().size(),
                p.getTotal());

        return listUsers(p);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void banUser(Long userId) {
        log.info("开始封号，targetUserId={}", userId);

        User user = userMapper.selectStatusById(userId);
        if (user == null) {
            throw new BusinessException("被封用户不存在");
        }

        int rows = userMapper.updateStatusWithCas(
                userId,
                UserAccountStatus.DISABLED.getCode(),
                UserAccountStatus.ENABLED.getCode()
        );

        if (rows == 0) {
            log.warn("【并发冲突】封号失败，用户状态已被其他管理员修改或者本身已被封号，userId={}", userId);
            throw new BusinessException("用户状态已被其他管理员修改或者本身已被封号");
        }

        redisTemplate.delete(LOGIN_USER + ":" + user.getUsername());

        log.info("封号成功：userId={}, username={}", userId, user.getUsername());
    }

    @Override
    public void unbanUser(Long userId) {
        log.info("开始解封，targetUserId={}", userId);

        User user = userMapper.selectStatusById(userId);
        if (user == null) {
            throw new BusinessException("解封用户不存在");
        }

        int rows = userMapper.updateStatusWithCas(
                userId,
                UserAccountStatus.ENABLED.getCode(),
                UserAccountStatus.DISABLED.getCode()
        );

        if (rows == 0) {
            log.warn("【并发冲突】解封失败，用户状态已被其他管理员修改或已经解封，userId={}", userId);
            throw new BusinessException("用户状态已被其他管理员修改或已经解封");
        }

        log.info("解封成功：userId={}, username={}", userId, user.getUsername());
    }

    @Override
    @Transactional(rollbackFor =Exception.class)
    public String resetPassword(Long userId) {
        log.info("开始重置密码，targetUserId={}", userId);

        User user = userMapper.selectStatusById(userId);
        if (user == null) {
            throw new BusinessException("重置用户不存在");
        }

        String newPassword = randomPassword();

        String encodedPassword = passwordEncoder.encode(newPassword);

        int rows = userMapper.resetPasswordCas(userId, encodedPassword);
        if(rows == 0){
            throw new BusinessException("重置密码失败，用户状态发生变化，请重试");
        }

        try {
            redisTemplate.delete(LOGIN_USER + ":" + user.getUsername());
        } catch (RedisConnectionFailureException | RedisCommandTimeoutException e) {
            log.error("重置密码：删除登录缓存失败，无法强制下线用户，userId={},username={}", userId, user.getUsername(), e);

            throw new BusinessException("重置密码失败，当前无法踢除用户在线会话，请稍后重试");
        }

        log.info("重置密码成功：userId={}, username={}", userId, user.getUsername());
        return newPassword;
    }

    private String randomPassword() {
        char[] chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789".toCharArray();
        SecureRandom random = new SecureRandom();

        int pwdLen = 8;
        StringBuilder sb = new StringBuilder(pwdLen);
        for (int i = 0; i < pwdLen; i++) {
            int index = random.nextInt(chars.length);
            sb.append(chars[index]);
        }
        return sb.toString();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String forceChangePassword(UpdateUserPasswordDto updateUserPasswordDto) {
        String username = updateUserPasswordDto.getUsername();
        log.info("开始强制修改密码，targetUsername={}", username);

        String oldPassword = updateUserPasswordDto.getOldPassword();
        String newPassword = updateUserPasswordDto.getNewPassword();

        User user = userMapper.selectByUsername(username);
        if (user == null) {
            log.warn("强制修改密码失败：用户不存在，username={}", username);
            throw new BusinessException("用户不存在");
        }
        if(user.getStatus()==0){
            log.warn("该用户已被封禁");
            throw new BusinessException("该用户已被封禁");
        }

        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            log.warn("强制修改密码失败：旧密码错误，username={}", username);
            throw new BusinessException("旧密码错误");
        }

        String encodedNewPassword = passwordEncoder.encode(newPassword);

        int updateRows = userMapper.updatePasswordAndTempFlagCasById(
                user.getId(),
                encodedNewPassword,
                user.getPassword()
        );

        if (updateRows == 0) {
            log.warn("【并发冲突】强制改密码失败，用户密码已被其他操作修改,username={}",username);
            throw new BusinessException("用户信息已变更，请刷新重试");
        }
        return newPassword;
    }

    private PageVo<User> listUsers(Page<User> p) {
        List<User> userList = p.getRecords();
        long total = p.getTotal();
        long pageNum = p.getCurrent();
        long pages = p.getPages();
        long pageSize = p.getSize();

        return new PageVo<>(userList, total, pageNum, pages, pageSize);
    }

    private void checkAccountLocked(String account) {
        String lockKey = LOGIN_LOCK + account;
        Boolean isLocked = redisTemplate.hasKey(lockKey);
        if (Boolean.TRUE.equals(isLocked)) {
            Long expireTime = redisTemplate.getExpire(lockKey, TimeUnit.MINUTES);
            log.info("账号已被锁定，account={}, 剩余锁定时间={}分钟", account, expireTime);
            String message = String.format("账号已被锁定，请%d分钟后重试", expireTime);
            throw new BusinessException(message);
        }
    }

    public void recordLoginFail(String account) {
        String failKey = LOGIN_FAIL + account;
        Long failCount = 0L;
        boolean redisAvailable = true;
        try {
            failCount = redisTemplate.opsForValue().increment(failKey);
        } catch (RedisConnectionFailureException e) {
            log.warn("登录失败计数Redis宕机，执行降级，放弃失败次数统计", e);
            redisAvailable = false;
        }

        if (!redisAvailable) {
            return;
        }

        if (failCount == 1) {
            redisTemplate.expire(failKey, LOGIN_FAIL_MINUTES, TimeUnit.MINUTES);
        }

        if (failCount >= MAX_FAIL_COUNT) {
            String lockKey = LOGIN_LOCK + account;
            redisTemplate.opsForValue().set(lockKey, "locked",
                    LOGIN_LOCK_MINUTES, TimeUnit.MINUTES);
            redisTemplate.delete(failKey);
            throw new BusinessException("密码错误次数过多，账号已被锁定");
        }

        int remaining = MAX_FAIL_COUNT - failCount.intValue();
        throw new BusinessException("密码错误，还剩 " + remaining + " 次尝试机会");
    }

    private void clearLoginFail(String account) {
        String failKey = LOGIN_FAIL + account;
        log.info("登录成功，清除登录失败记录：account={}", account);
        redisTemplate.delete(failKey);
    }
}
