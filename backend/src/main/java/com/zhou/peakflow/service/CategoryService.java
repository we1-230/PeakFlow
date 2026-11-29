package com.zhou.peakflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.zhou.peakflow.dto.product.AddCategoryDto;
import com.zhou.peakflow.dto.product.UpdateCategoryDto;
import com.zhou.peakflow.pojo.Category;

import java.util.List;

public interface CategoryService extends IService<Category> {
    List<Category> getEnabledCategories();

    void addCategory(AddCategoryDto categoryDto);

    void updateCategory(UpdateCategoryDto categoryDto);

    void deleteCategory(Long id);
}
