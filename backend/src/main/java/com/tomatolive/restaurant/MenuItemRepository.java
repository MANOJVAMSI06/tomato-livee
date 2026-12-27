package com.tomatolive.restaurant;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MenuItemRepository extends JpaRepository<MenuItem, String> {
    List<MenuItem> findByRestaurantIdAndAvailableTrueOrderByCategoryAscNameAsc(String restaurantId);
    List<MenuItem> findByRestaurantId(String restaurantId);
}
