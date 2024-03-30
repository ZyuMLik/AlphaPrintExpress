package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.repository.PostPrintingProcessingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PostPrintingProcessingServiceImpl implements PricesService<PostPrintingProcessing> {

    @Autowired
    private PostPrintingProcessingRepository postPrintingProcessingRepository;

    @Override
    public List<PostPrintingProcessing> getAllPrice() {
        return postPrintingProcessingRepository.findAll();
    }

    @Override
    public void savePrice(PostPrintingProcessing postPrintingProcessing) {
        postPrintingProcessingRepository.save(postPrintingProcessing);
    }

    @Override
    public PostPrintingProcessing getPrice(int id) {
        return postPrintingProcessingRepository.getReferenceById(id);
    }

    @Override
    public void deletePrice(int id) {
        postPrintingProcessingRepository.deleteById(id);
    }
}
