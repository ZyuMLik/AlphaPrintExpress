package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PaperServiceImpl implements PaperService{
    @Autowired
    private PaperRepository paperRepository;
    @Override
    public List<Paper> getAllPapers() {
        List<Paper> papers = paperRepository.findAllByDensity(300);
        System.out.println(papers);
        return papers;
    }
}
