package qupath.ext.savia

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import static org.junit.jupiter.api.Assertions.*

class CsvTableTest {
    @TempDir File directory
    CsvTable open() { new CsvTable(new File(directory, 'table.csv').toPath(), ['id', 'value'], { it.id }) }

    @Test void appendsReplacesAndRemovesRows() {
        def table = open()
        table.put([id: 'a', value: 'x, "y"\nz'])
        table.put([id: 'b', value: null])
        assertEquals('id,value\na,"x, ""y""\nz"\nb,\n', new File(directory, 'table.csv').getText('UTF-8'))
        table.put([id: 'a', value: 'Adenóma'])
        assertEquals([[id: 'a', value: 'Adenóma'], [id: 'b', value: '']], open().rows.toList())
        table.put([id: 'c', value: '1'], ['a'])
        assertEquals(['b', 'c'], open().rows*.id)
        assertEquals(['table.csv'], directory.list().toList())
    }
    @Test void readsSpreadsheetOutputAndRejectsDamagedFiles() {
        def file = new File(directory, 'table.csv')
        file.setText('\uFEFFid,value\r\na,1\r\n', 'UTF-8')
        assertEquals([[id: 'a', value: '1']], open().rows.toList())
        ['id;value\n', 'id,value\na\n', ''].each { text ->
            file.text = text
            assertThrows(IllegalArgumentException) { open() }
        }
    }
}
