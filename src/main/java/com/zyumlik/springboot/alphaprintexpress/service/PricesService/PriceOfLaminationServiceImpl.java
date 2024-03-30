package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfLaminationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PriceOfLaminationServiceImpl implements PricesService<PriceOfLamination>{

    @Autowired
    PriceOfLaminationRepository priceOfLaminationRepository;
    @Override
    public List<PriceOfLamination> getAllPrice() {
        return priceOfLaminationRepository.findAll();
    }

    @Override
    public void savePrice(PriceOfLamination priceOfLamination) {
        priceOfLaminationRepository.save(priceOfLamination);
    }

    @Override
    public PriceOfLamination getPrice(int id) {
        return priceOfLaminationRepository.getReferenceById(id);
    }

    @Override
    public void deletePrice(int id) {
        priceOfLaminationRepository.deleteById(id);
    }
}
