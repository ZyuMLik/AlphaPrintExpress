package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Calculator.PlotterCircles;
import com.zyumlik.springboot.alphaprintexpress.repository.PlotterCirclesRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PlotterCirclesServiceImpl implements PlotterCirclesService{
    @Autowired
    private PlotterCirclesRepository plotterCirclesRepository;
    @Override
    public List<PlotterCircles> getAllPlotterCircles() {
        return plotterCirclesRepository.findAll();
    }

    @Override
    public void savePlotterCircles(PlotterCircles plotterCircles) {
        plotterCirclesRepository.save(plotterCircles);

    }

    @Override
    public PlotterCircles getPlotterCircles(int id) {
        return plotterCirclesRepository.getReferenceById(id);
    }

    @Override
    public void deletePlotterCircles(int id) {
        plotterCirclesRepository.deleteById(id);
    }
}
