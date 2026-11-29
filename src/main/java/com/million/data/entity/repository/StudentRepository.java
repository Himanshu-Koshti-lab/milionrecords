package com.million.data.entity.repository;

import com.million.data.entity.Student;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import java.util.List;

@Repository
public interface StudentRepository extends JpaRepository<Student, Long> {

    /**
     * Keyset pagination over student IDs: returns up to {@code limit} IDs greater than {@code afterId},
     * in ascending order. Only IDs are loaded, never whole entities.
     */
    @Query("select s.id from Student s where s.id > :afterId order by s.id")
    List<Long> findIdsAfter(@Param("afterId") long afterId, Limit limit);

    /**
     * Stamps {@code processed_at} on all given students with one bulk UPDATE (no entities loaded).
     *
     * @return the number of rows updated
     */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("update Student s set s.processedAt = :processedAt where s.id in :ids")
    int markProcessed(@Param("ids") List<Long> ids, @Param("processedAt") LocalDateTime processedAt);

    long countByProcessedAtIsNull();

    /** Highest student ID, or 0 if the table is empty. New students are generated after it. */
    @Query("select coalesce(max(s.id), 0) from Student s")
    long findMaxId();
}
