package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfPrintingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PriceOfPrintingServiceImpl implements PricesService<PriceOfPrinting> {

    @Autowired
    PriceOfPrintingRepository priceOfPrintingRepository;


    @Override
    public List<PriceOfPrinting> getAllPrice() {
        return priceOfPrintingRepository.findAll();
    }

    @Override
    public void savePrice(PriceOfPrinting priceOfPrinting) {
        priceOfPrintingRepository.save(priceOfPrinting);
    }

    @Override
    public PriceOfPrinting getPrice(int id) {
        return priceOfPrintingRepository.getReferenceById(id);
    }

    @Override
    public void deletePrice(int id) {
        priceOfPrintingRepository.deleteById(id);
    }
}
