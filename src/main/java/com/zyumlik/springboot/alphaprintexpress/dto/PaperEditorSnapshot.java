package com.zyumlik.springboot.alphaprintexpress.dto;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;

public record PaperEditorSnapshot(PaperWriteResult paper, String version) {
    public static PaperEditorSnapshot from(Paper paper) {
        return new PaperEditorSnapshot(PaperWriteResult.from(paper), Long.toString(paper.getVersion()));
    }
}
