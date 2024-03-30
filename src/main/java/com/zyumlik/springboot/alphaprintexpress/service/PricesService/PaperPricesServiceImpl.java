package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperPricesRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PaperPricesServiceImpl implements PricesService<PaperPrices>{

    @Autowired
    private PaperPricesRepository paperPricesRepository;

    @Override
    public List<PaperPrices> getAllPrice() {
        return paperPricesRepository.findAll();
    }

    @Override
    public void savePrice(PaperPrices paperPrices) {
        paperPricesRepository.save(paperPrices);

    }

    @Override
    public PaperPrices getPrice(int id) {
        return paperPricesRepository.getReferenceById(id);
    }

    @Override
    public void deletePrice(int id) {
        paperPricesRepository.deleteById(id);
    }
}
