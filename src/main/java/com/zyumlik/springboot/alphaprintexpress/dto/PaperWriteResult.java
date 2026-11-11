package com.zyumlik.springboot.alphaprintexpress.dto;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import java.time.Instant;

public record PaperWriteResult(int id, String cell, String name, int density, int width, int height,
                               int sheets, Instant dateOfChanges, OfficeView officePaper) {

    public static PaperWriteResult from(Paper paper) {
        var office = paper.getOfficePaper();
        var date = paper.getDateOfChanges();
        return new PaperWriteResult(paper.getId(), paper.getCell(), paper.getName(), paper.getDensity(),
                paper.getWidth(), paper.getHeight(), paper.getSheets(), date == null ? null : Instant.ofEpochMilli(date.getTime()),
                office == null ? null : new OfficeView(office.getId(), office.getOffice()));
    }

    public record OfficeView(int id, String office) {}
}
