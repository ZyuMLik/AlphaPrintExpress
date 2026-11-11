package com.zyumlik.springboot.alphaprintexpress.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.Data;

import java.util.Date;

@Entity
@Table(name = "paper_logs")
@Data
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class PaperLogs {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private long id;

    @Column(name = "date_correction")
    private Date dateCorrection;

    @Column(name = "paper_old", columnDefinition = "TEXT")
    private String paperOld;

    @Column(name = "paper_update", columnDefinition = "TEXT")
    private String paperUpdate;

    @Column(name = "paper_correction", columnDefinition = "TEXT")
    private String paperCorrection;

    @ManyToOne(cascade = {CascadeType.PERSIST, CascadeType.DETACH, CascadeType.REFRESH, CascadeType.MERGE})
    @JoinColumn(name = "office_id")
    private Office officePaperLog;
}
