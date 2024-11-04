package com.zyumlik.springboot.alphaprintexpress.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "offices")
@Data
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class Office {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private int id;

    @Column(name = "office")
    private String office;

    @OneToMany(
            mappedBy = "officePaper",
            cascade = {CascadeType.PERSIST, CascadeType.DETACH, CascadeType.REFRESH, CascadeType.MERGE})
    @JsonIgnore
    private List<Paper> paperList;

    @OneToMany(mappedBy = "officePaperLog",
            cascade = {CascadeType.PERSIST, CascadeType.DETACH, CascadeType.REFRESH, CascadeType.MERGE})
    @JsonIgnore
    private List<PaperLogs> paperLogsList;

    public void addPaperToOffice(Paper paper) {
        if (paperList == null) paperList = new ArrayList<>();
        paperList.add(paper);
        paper.setOfficePaper(this);
    }

    public void addPaperLogsToOffice(PaperLogs paperLogs) {
        if (paperLogsList == null) paperLogsList = new ArrayList<>();
        paperLogsList.add(paperLogs);
        paperLogs.setOfficePaperLog(this);
    }


    @Override
    public String toString() {
        return "Office{" +
                "id=" + id +
                ", office='" + office + '\'' +
                '}';
    }
}
