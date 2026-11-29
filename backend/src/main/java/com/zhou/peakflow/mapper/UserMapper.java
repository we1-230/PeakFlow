package com.zhou.peakflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhou.peakflow.pojo.User;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface UserMapper extends BaseMapper<User> {
    @Insert("insert into user(username, password, email,phone, nickname ,avatar, status) " +
            "values(#{username}, #{password}, #{email}, #{phone},#{nickname},#{avatar}, #{status})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int customInsert(User user);

    @Insert("INSERT INTO user_role (user_id, role_id) " +
            "SELECT u.id, 1 " +
            "FROM user u " +
            "WHERE u.username = #{username} AND u.deleted = 0")
    void userRole(@Param("username") String username);

    @Select("SELECT * FROM user WHERE username = #{username} AND deleted = 0")
    User selectByUsername(@Param("username") String username);

    @Select("SELECT * FROM user WHERE id = #{userId} AND deleted = 0")
    User selectStatusById(@Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM user WHERE username = #{username} AND deleted = 0")
    int countByUsername(@Param("username") String username);

    @Select("SELECT COUNT(*) FROM user WHERE email = #{email} AND deleted = 0")
    int countByEmail(@Param("email") String email);

    @Select("SELECT DISTINCT p.perm_code AS perm_code " +
            "FROM `user` u " +
            "JOIN user_role ur ON u.id = ur.user_id " +
            "JOIN `role` r ON ur.role_id = r.id " +
            "JOIN role_permission rp ON r.id = rp.role_id " +
            "JOIN permission p ON rp.permission_id = p.id " +
            "WHERE u.username = #{username} AND u.deleted = 0")
    List<String> selectPermissionsByUsername(@Param("username") String username);

    @Update("UPDATE user SET last_login_time = NOW(), last_login_ip = #{ip} WHERE id = #{userId} AND deleted = 0")
    int updateLastLogin(@Param("userId") Long userId, @Param("ip") String ip);

    @Update("UPDATE user SET avatar = #{avatar} WHERE username = #{username} AND deleted = 0 AND status = 1")
    void updateAvatarByUsername(@Param("avatar") String avatar, @Param("username") String username);

    @Update("UPDATE user SET nickname = #{nickname}, update_time = NOW() WHERE username = #{username} AND deleted = 0 AND status = 1")
    void updateNicknameByUsername(@Param("nickname") String nickname, @Param("username") String username);

    @Insert("INSERT INTO login_log (user_id,username, ip,login_time,remark) VALUES (#{userId},#{username},#{ip},NOW(),'登录成功')")
    void insertLoginLog(@Param("userId") Long userId, @Param("username") String username, @Param("ip") String ip);

    @Update("UPDATE user SET status = #{newStatus}, update_time = NOW() " +
            "WHERE id = #{userId} AND status = #{oldStatus} AND deleted = 0")
    int updateStatusWithCas(@Param("userId") Long userId,
                            @Param("newStatus") Integer newStatus,
                            @Param("oldStatus") Integer oldStatus);

    @Update("UPDATE user SET password = #{newPassword}, update_time = NOW() " +
            "WHERE id = #{userId} AND password = #{oldPassword} AND deleted = 0 AND status = 1")
    int updatePasswordWithCas(@Param("userId") Long userId,
                              @Param("newPassword") String newPassword,
                              @Param("oldPassword") String oldPassword);

    @Update("UPDATE user " +
            "SET password = #{newEncodePwd}, is_temp_password = 0 " +
            "WHERE id = #{id} AND password = #{oldEncodePwd} AND deleted = 0 AND status = 1")
    int updatePasswordAndTempFlagCasById(@Param("id") Long id,
                                         @Param("newEncodePwd") String newEncodePwd,
                                         @Param("oldEncodePwd") String oldEncodePwd);

    @Update("UPDATE user SET password = #{encodedPassword}, is_temp_password = 1, update_time = NOW() " +
            "WHERE id = #{userId} AND deleted = 0 AND status = 1")
    int resetPasswordCas(@Param("userId") Long userId,
                         @Param("encodedPassword") String encodedPassword);

    @Select("SELECT COUNT(*) FROM user WHERE deleted = 0")
    Long countAllUsers();

    @Select("SELECT COUNT(*) FROM user WHERE deleted = 0 AND status = 1")
    Long countActiveUsers();
}
