package com.million.data.entity.repository;

import com.million.data.entity.MasterBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MasterBatchRepository extends JpaRepository<MasterBatch, Long> {

    Optional<MasterBatch> findTopByOrderByMasterIdDesc();

    List<MasterBatch> findAllByOrderByMasterIdDesc();
}
