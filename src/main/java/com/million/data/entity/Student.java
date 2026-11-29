package com.million.data.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.springframework.data.domain.Persistable;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Entity
@Table(name = "students")
@Getter
@Setter
@ToString
@NoArgsConstructor
public class Student implements Persistable<Long> {

    private static final String[] DEPARTMENTS = {
            "Computer Science", "Mechanical", "Electrical", "Civil", "Biotech", "Electronics"
    };
    private static final String[] NAMES = {
            "Aarav", "Vivaan", "Aditya", "Sai", "Arjun", "Krishna", "Ishaan", "Rohan", "Dev", "Aryan"
    };

    @Id
    private Long id;

    private String name;

    private String deptName;

    private int age;

    /** When this student was last processed by a batch run; null if never. Set in bulk, one UPDATE per sub-batch. */
    private LocalDateTime processedAt;

    /**
     * IDs are assigned by the application, so Spring Data cannot tell new rows from existing ones.
     * Without this flag every save() does a merge(), which runs a SELECT before each INSERT.
     */
    @Transient
    @ToString.Exclude
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean newEntity = true;

    public Student(Long id, String name, String deptName, int age) {
        this.id = id;
        this.name = name;
        this.deptName = deptName;
        this.age = age;
    }

    @Override
    @JsonIgnore
    public boolean isNew() {
        return newEntity;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.newEntity = false;
    }

    /**
     * Generates {@code count} random students with IDs {@code firstId .. firstId + count - 1}.
     */
    public static List<Student> generateStudents(long firstId, int count) {
        List<Student> students = new ArrayList<>(count);
        ThreadLocalRandom random = ThreadLocalRandom.current();

        for (long id = firstId; id < firstId + count; id++) {
            String name = NAMES[random.nextInt(NAMES.length)];
            String dept = DEPARTMENTS[random.nextInt(DEPARTMENTS.length)];
            int age = 18 + random.nextInt(10); // Age between 18 and 27

            students.add(new Student(id, name + " " + (1000 + random.nextInt(9000)), dept, age));
        }

        return students;
    }
}
