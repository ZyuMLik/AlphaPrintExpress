package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;

import java.util.List;

public interface OfficeService {
    public List<Office> getAllOffice();
    public Office getOffice(int id);
}
