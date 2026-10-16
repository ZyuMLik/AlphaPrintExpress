package com.zyumlik.springboot.alphaprintexpress.controller.REST;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.PlotterCircles;
import lombok.Data;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TestIntmash {

    @GetMapping("/devices/1")
    public Device getAllPlotterCircles() {
        Device device = new Device();
        device.batteryTemperatureData = 10;
        device.voltageGroupBattery_01 = 10;
        device.voltageElementBattery_01 = 10;
        System.out.println(device);
        return device;
    }
}
@Data
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
class Device{
    int batteryTemperatureData;
    int voltageGroupBattery_01;
    int voltageElementBattery_01;
    int asymmetryData;
    int voltageGroupBattery_02;
    int voltageElementBattery_02;
    int switchStatus;
}
