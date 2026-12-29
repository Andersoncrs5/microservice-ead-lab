package com.lab.eda.inventory.repositories;

import com.lab.eda.inventory.entities.Product;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    @Query("SELECT COALESCE(SUM(p.availableQty), 0) FROM Product p")
    long sumAvailable();

    @Query("SELECT COALESCE(SUM(p.reservedQty), 0) FROM Product p")
    long sumReserved();
}
