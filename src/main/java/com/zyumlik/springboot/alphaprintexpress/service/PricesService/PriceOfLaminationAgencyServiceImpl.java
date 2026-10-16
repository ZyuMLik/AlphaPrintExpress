package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfLaminationAgencyRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfLaminationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PriceOfLaminationAgencyServiceImpl implements PricesService<PriceOfLaminationAgency>{

    @Autowired
    PriceOfLaminationAgencyRepository priceOfLaminationAgencyRepository;
    @Override
    public List<PriceOfLaminationAgency> getAllPrice() {
        return priceOfLaminationAgencyRepository.findAll();
    }

    @Override
    public void savePrice(PriceOfLaminationAgency priceOfLaminationAgency) {
        priceOfLaminationAgencyRepository.save(priceOfLaminationAgency);
    }

    @Override
    public PriceOfLaminationAgency getPrice(int id) {
        return priceOfLaminationAgencyRepository.getReferenceById(id);
    }

    @Override
    public void deletePrice(int id) {
        priceOfLaminationAgencyRepository.deleteById(id);
    }
}
