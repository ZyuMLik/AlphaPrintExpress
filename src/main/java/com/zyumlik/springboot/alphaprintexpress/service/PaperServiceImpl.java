package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PaperServiceImpl implements PaperService{
    @Autowired
    private PaperRepository paperRepository;
    @Override
    public List<Paper> getAllPapers() {
        List<Paper> papers = paperRepository.findAll();
        return papers;
    }

    @Override
    public Paper getPaper(int id) {
        return paperRepository.findById(id).orElseThrow(() ->
                new PaperWriteException(PaperWriteException.Reason.NOT_FOUND, "Позиция бумаги не найдена"));
    }

}
