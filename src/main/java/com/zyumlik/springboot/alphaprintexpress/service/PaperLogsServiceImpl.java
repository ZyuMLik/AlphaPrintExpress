package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperLogsRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;

@Service
public class PaperLogsServiceImpl implements PaperLogsService{

    @Autowired
    private PaperLogsRepository paperLogsRepository;
    @Override
    public List<PaperLogs> getAllPaperLogs() {
        return paperLogsRepository.findAll();
    }

    @Override
    public PaperLogs formationOfPaperLog(Paper paperOld, Paper paperUpdate) {
        PaperLogs paperLogs = new PaperLogs();
        paperLogs.setDateCorrection(new Date());
        paperLogs.setOfficePaperLog(paperUpdate != null? paperUpdate.getOfficePaper() : paperOld.getOfficePaper());

        if (paperOld == null) paperLogs.setPaperOld("Добавление");
        else paperLogs.setPaperOld(
                paperOld.getCell()
                        + ",<br>" + paperOld.getName()
                        + ",<br>" + paperOld.getDensity() + " г/м2"
                        + ", " + paperOld.getWidth() + "х" + paperOld.getHeight() + " мм"
                        + ", " + paperOld.getSheets() + "л."


                );

        if (paperUpdate == null) paperLogs.setPaperUpdate("Удаление");
        else paperLogs.setPaperUpdate(
                paperUpdate.getCell()
                        + ",<br>" + paperUpdate.getName()
                        + ",<br>" + paperUpdate.getDensity() + " г/м2"
                        + ", " + paperUpdate.getWidth() + "х" + paperUpdate.getHeight() + " мм"
                        + ", " + ((paperOld == null? 0:  paperOld.getSheets()) + paperUpdate.getSheets()) + "л."


        );
        String correction = "";
        if (paperOld != null && paperUpdate != null) {


            if (!paperOld.getCell().equals(paperUpdate.getCell())) correction += String.format("%s -> %s<br>", paperOld.getCell(), paperUpdate.getCell());
            if (paperOld.getOfficePaper().getId() != paperUpdate.getOfficePaper().getId()) correction += String.format("%s -> %s<br>", paperOld.getOfficePaper().getOffice(), paperUpdate.getOfficePaper().getOffice());
            if (!paperOld.getName().equals(paperUpdate.getName())) correction += String.format("%s -><br>%s<br>", paperOld.getName(), paperUpdate.getName());
            if (paperOld.getDensity() != paperUpdate.getDensity()) correction += String.format("%d -> %d г/м2 (мкн)<br>", paperOld.getDensity(), paperUpdate.getDensity());
            if (paperOld.getWidth() != paperUpdate.getWidth() || paperOld.getHeight() != paperUpdate.getHeight())
                correction += String.format("%dx%d -> %dx%d<br>", paperOld.getWidth(), paperOld.getHeight(), paperUpdate.getWidth(), paperUpdate.getHeight());
            if (paperUpdate.getSheets() != 0) correction += String.format("%d л", paperUpdate.getSheets());

            if (correction.isEmpty()) paperLogs.setPaperCorrection("--");
            else paperLogs.setPaperCorrection(correction);
        } else paperLogs.setPaperCorrection("--");



//        System.out.println(paperLogs);
//        paperLogsRepository.save(paperLogs);

        return paperLogs;
    }

    @Override
    public PaperLogs getPaperLog(long id) {
        return paperLogsRepository.getReferenceById(id);
    }

    @Override
    public void deletePaperLog(long id) {
        paperLogsRepository.deleteById(id);
    }
}
