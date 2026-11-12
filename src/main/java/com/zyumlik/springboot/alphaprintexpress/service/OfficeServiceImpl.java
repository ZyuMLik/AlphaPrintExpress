package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.repository.OfficeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class OfficeServiceImpl implements OfficeService{

    @Autowired
    private OfficeRepository officeRepository;
    @Override
    public List<Office> getAllOffice() {
        return officeRepository.findAll();
    }

    @Override
    public Office getOffice(int id) {
        return officeRepository.getReferenceById(id);
    }

}
