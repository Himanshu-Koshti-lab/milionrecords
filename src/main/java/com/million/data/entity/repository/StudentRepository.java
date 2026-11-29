package com.million.data.entity.repository;

import com.million.data.entity.Student;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface StudentRepository extends JpaRepository<Student, Long> {

    /**
     * Keyset pagination over student IDs: returns up to {@code limit} IDs greater than {@code afterId},
     * in ascending order. Only IDs are loaded, never whole entities.
     */
    @Query("select s.id from Student s where s.id > :afterId order by s.id")
    List<Long> findIdsAfter(@Param("afterId") long afterId, Limit limit);
}
