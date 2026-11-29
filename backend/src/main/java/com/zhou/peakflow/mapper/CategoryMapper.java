package com.zhou.peakflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhou.peakflow.dto.product.UpdateCategoryDto;
import com.zhou.peakflow.pojo.Category;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface CategoryMapper extends BaseMapper<Category> {
    @Update("""
        UPDATE category c
        SET c.name = #{name},
            c.icon = #{icon},
            c.sort = #{sort},
            c.status = #{status},
            c.update_time = NOW()
        WHERE c.id = #{id}
          AND c.deleted = 0
          AND (
              #{status} = 1
              OR NOT EXISTS (
                  SELECT 1 FROM product p
                  WHERE p.category_id = c.id
                    AND p.deleted = 0
              )
          )
        """)
    int updateCategoryWithCheck(UpdateCategoryDto dto);

    @Update("""
            UPDATE category c
            SET c.deleted = 1,
                c.update_time = NOW()
            WHERE c.id = #{id}
              AND c.deleted = 0
              AND NOT EXISTS (
                  SELECT 1 FROM product p
                  WHERE p.category_id = c.id
                    AND p.deleted = 0
              )
            """)
    int deleteCategoryIfNoProduct(@Param("id") Long id);

    @Select("SELECT COUNT(*) FROM category WHERE deleted = 0")
    Long countAllCategories();
}
