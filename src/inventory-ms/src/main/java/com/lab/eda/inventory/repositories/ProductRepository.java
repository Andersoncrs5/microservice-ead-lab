package com.lab.eda.inventory.repositories;

import com.lab.eda.inventory.entities.Product;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<Product, UUID> {}
