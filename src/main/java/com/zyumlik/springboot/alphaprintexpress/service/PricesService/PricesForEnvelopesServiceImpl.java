package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.model.PricesForEnvelopes;
import com.zyumlik.springboot.alphaprintexpress.repository.PricesForEnvelopesRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PricesForEnvelopesServiceImpl implements PricesService<PricesForEnvelopes>{

    @Autowired
    PricesForEnvelopesRepository pricesForEnvelopesRepository;


    @Override
    public List<PricesForEnvelopes> getAllPrice() {
        return pricesForEnvelopesRepository.findAll();
    }

    @Override
    public void savePrice(PricesForEnvelopes pricesForEnvelopes) {
        pricesForEnvelopesRepository.save(pricesForEnvelopes);

    }

    @Override
    public PricesForEnvelopes getPrice(int id) {
        return pricesForEnvelopesRepository.getReferenceById(id);
    }

    @Override
    public void deletePrice(int id) {
        pricesForEnvelopesRepository.deleteById(id);

    }
}
