package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Calculator.PlotterCircles;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;

import java.util.List;

public interface PlotterCirclesService {
    public List<PlotterCircles> getAllPlotterCircles();
    public void savePlotterCircles(PlotterCircles plotterCircles);
    public PlotterCircles getPlotterCircles(int id);
    public void deletePlotterCircles(int id);
}
