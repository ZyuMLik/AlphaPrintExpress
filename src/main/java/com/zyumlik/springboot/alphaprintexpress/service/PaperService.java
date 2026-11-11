package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;

import java.util.List;

public interface PaperService {
    public List<Paper> getAllPapers();
    public Paper getPaper(int id);

}
