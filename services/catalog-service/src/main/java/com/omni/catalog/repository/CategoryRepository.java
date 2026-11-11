package com.omni.catalog.repository;


import com.omni.catalog.entity.Category;
import com.omni.catalog.entity.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface CategoryRepository extends JpaRepository<Category, UUID> {

    @Query("select c from Category c order by c.sortOrder, c.name")
    List<Category> findAllOrdered();

    List<Category> findByStatusOrderBySortOrderAscNameAsc(ActiveStatus status);

    boolean existsBySlug(String slug);

    boolean existsBySlugAndIdNot(String slug, UUID id);
}
