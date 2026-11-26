package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.model.Calculator.Calculator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CalculatorCuttingTest {

    // Columns: case | sheet W | sheet H | product W | product H | marks (mm) | run | per sheet | sheets
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            Horizontal placement only      | 100 |  50 |  90 |  40 | 0   |  1 |  1 | 1
            Vertical placement only        |  50 | 100 |  90 |  40 | 0   |  1 |  1 | 1
            Both orientations place two   | 108 | 108 |  60 |  40 | 0   |  4 |  2 | 2
            Square product in a 3 × 4 grid | 108 | 128 |  30 |  30 | 0   | 12 | 12 | 1
            Exact fit at 100.5 × 150.5     | 108 | 158 | 100 | 150 | 0.5 |  1 |  1 | 1
            Product 1 mm wider than fit    | 108 | 158 | 101 | 150 | 0.5 |  1 |  0 | 0
            Margin rules out sheet width   | 107 | 158 | 100 | 150 | 0   |  1 |  0 | 0
            Margin rules out sheet height  | 108 | 157 | 100 | 150 | 0   |  1 |  0 | 0
            Same product fits with no marks| 108 | 158 | 100 | 150 | 0   |  1 |  1 | 1
            1 mm marks rule out the fit    | 108 | 158 | 100 | 150 | 1   |  1 |  0 | 0
            """)
    void placesRectanglesWithinUsableArea(String scenario, int sheetWidth, int sheetHeight,
                                          int productWidth, int productHeight, double marks, int quantity,
                                          int expectedCapacity, int expectedSheets) {
        assertLayout(sheetWidth, sheetHeight, productWidth, productHeight, marks, quantity,
                expectedCapacity, expectedSheets);
    }

    // The 324 × 487 sheet has 316.5 × 479.5 mm usable area.
    // Hand-counted grids in entered / rotated orientation:
    // card 3×9 / 6×5, A6 2×3 / 2×4, A5 2×2 / 1×3, A4 1×1 / 1×2, A3 1×1 / 0×1.
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            Business card | 324 | 487 |  90 |  50 | 2.5 | 30 | 30 | 1
            A6            | 324 | 487 | 105 | 148 | 3   | 16 |  8 | 2
            A5            | 324 | 487 | 148 | 210 | 3   |  9 |  4 | 3
            A4            | 324 | 487 | 210 | 297 | 3   |  3 |  2 | 2
            A3            | 324 | 487 | 297 | 420 | 3   |  1 |  1 | 1
            """)
    void usesTheMoreSpaciousOrientationOnThePrintingSheet(String scenario, int sheetWidth, int sheetHeight,
                                                          int productWidth, int productHeight, double marks,
                                                          int quantity, int expectedCapacity, int expectedSheets) {
        assertLayout(sheetWidth, sheetHeight, productWidth, productHeight, marks, quantity,
                expectedCapacity, expectedSheets);
    }

    // Usable areas: 316.5 × 479.5 mm and 312.5 × 442.5 mm.
    // Hand-counted grids in entered / rotated orientation: 5×5 / 3×9 and 5×4 / 3×8.
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            324 × 487 with 3 mm   | 324 | 487 | 50 | 90 | 3   | 49 | 27 | 2
            SRA3 with 2.5 mm      | 320 | 450 | 50 | 90 | 2.5 | 49 | 24 | 3
            SRA3 with 3 mm        | 320 | 450 | 50 | 90 | 3   | 49 | 24 | 3
            """)
    void recordsBusinessCardCapacity(String scenario, int sheetWidth, int sheetHeight,
                                     int productWidth, int productHeight, double marks, int quantity,
                                     int expectedCapacity, int expectedSheets) {
        assertLayout(sheetWidth, sheetHeight, productWidth, productHeight, marks, quantity,
                expectedCapacity, expectedSheets);
    }

    // Four products fit in a 2 × 2 grid on 100.5 × 100.5 mm of usable area.
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            Two full sheets         | 108 | 108 | 50 | 50 | 0 |          8 | 4 |         2
            One product left over   | 108 | 108 | 50 | 50 | 0 |          9 | 4 |         3
            Less than a full sheet  | 108 | 108 | 50 | 50 | 0 |          3 | 4 |         1
            Empty run               | 108 | 108 | 50 | 50 | 0 |          0 | 4 |         0
            Largest int run         | 108 | 108 | 50 | 50 | 0 | 2147483647 | 4 | 536870912
            """)
    void countsSheetsForNonNegativeRuns(String scenario, int sheetWidth, int sheetHeight,
                                        int productWidth, int productHeight, double marks, int quantity,
                                        int expectedCapacity, int expectedSheets) {
        assertLayout(sheetWidth, sheetHeight, productWidth, productHeight, marks, quantity,
                expectedCapacity, expectedSheets);
    }

    // Characterization only. These expectations capture current behavior for invalid or extreme inputs.
    // A zero divisor casts positive infinity to Integer.MAX_VALUE. A 65536 × 65536 grid overflows int.
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            Negative run rounds to one sheet    |   108 |   108 |  50 | 50 |   0 | -1 |          4 |  1
            Negative full run yields -2 sheets  |   108 |   108 |  50 | 50 |   0 | -8 |          4 | -2
            Zero product width saturates to max |   108 |   108 |   0 | 60 |   0 |  1 | 2147483647 |  1
            Negative product width gives -1 fit |   108 |   108 | -60 | 60 |   0 |  1 |         -1 | -1
            One zero sheet side yields no fit   |     0 |   108 |  50 | 50 |   0 |  1 |          0 |  0
            Two zero sheet sides yield a fit   |     0 |     0 |   2 |  2 |   0 |  1 |          9 |  1
            Negative marks shrink the product  |   108 |   108 |  60 | 60 | -10 |  4 |          4 |  1
            Large grid overflows to zero       | 65544 | 65544 |   1 |  1 |   0 |  1 |          0 |  0
            """)
    void recordsCurrentBehaviorForInvalidOrExtremeInputs(String scenario, int sheetWidth, int sheetHeight,
                                                          int productWidth, int productHeight, double marks,
                                                          int quantity, int expectedCapacity, int expectedSheets) {
        assertLayout(sheetWidth, sheetHeight, productWidth, productHeight, marks, quantity,
                expectedCapacity, expectedSheets);
    }

    private static void assertLayout(int sheetWidth, int sheetHeight, int productWidth, int productHeight,
                                     double marks, int quantity, int expectedCapacity, int expectedSheets) {
        var calculator = new Calculator();
        calculator.setWidthPaper(sheetWidth);
        calculator.setHeightPaper(sheetHeight);
        calculator.setWidthProduct(productWidth);
        calculator.setHeightProduct(productHeight);
        calculator.setCutMarksDistance(marks);
        calculator.setQuantityOfProduct(quantity);

        assertAll(
                () -> assertEquals(expectedCapacity, calculator.cutting(), "products per sheet"),
                () -> assertEquals(expectedSheets, calculator.quantityOfSheets(), "sheets for the run")
        );
    }
}
