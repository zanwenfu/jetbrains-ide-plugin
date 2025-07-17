import com.example.jetbrainsplugin.parser.gumtree.Parser
import com.github.gumtreediff.client.Run
import com.github.gumtreediff.gen.TreeGenerators
import com.github.gumtreediff.matchers.MappingStore
import com.github.gumtreediff.matchers.Matchers
import com.github.gumtreediff.tree.Tree
import gumtree.spoon.AstComparator
import org.junit.jupiter.api.Test
import java.io.File


class ParserTest {

    /**
     * Reconstructs the original source code from a GumTree AST by using the
     * position (getPos()) and length (getLength()) of every leaf node.
     *
     * Assumes that the root node's length is the full length of the source.
     */
    fun convertTreeToSourceEnhanced(root: Tree): String {
        // The root node's getLength() represents the full source length.
        val totalLength = root.getLength()
        // Create a char array of that length, pre-filled with spaces.
        val charArray = CharArray(totalLength) { ' ' }

        // Get all leaf nodes (nodes with no children)
        val leaves = root.preOrder().filter { it.getChildren().isEmpty() }

        // For each leaf, copy its label into the char array at the given position.
        for (leaf in leaves) {
            val pos = leaf.getPos()
            val len = leaf.getLength()
            val label = leaf.getLabel()

            // If the label is longer than the recorded length, truncate; if shorter, use what we have.
            val token = if (label.length >= len) label.substring(0, len) else label

            // Safety check: only copy if positions are valid.
            if (pos >= 0 && pos + token.length <= totalLength) {
                for (i in token.indices) {
                    charArray[pos + i] = token[i]
                }
            }
        }
        return String(charArray)
    }



    @Test
    fun `test GumTree Jdt Parser`() {
        val dummy = """
            public class HelloWorld {
                public static void main(String[] args) {
                    System.out.println("Hello, world!");
                }
            }
        """.trimIndent()

        val parser = Parser()
        val baseline = parser.parseString(dummy)
        println(baseline!!.toTreeString())

    }

    @Test
    fun `test GumTree`() {
        val codeBaseline = File("src/test/kotlin/data/Duke.java")
        val codeModified = File("src/test/kotlin/data/Command.java")

        // 1) Compare them with AstComparator
        val comparator = AstComparator()
        val diff = comparator.compare(codeBaseline, codeModified)

        // 2) Retrieve the changedNode() or rootOperations, etc.
        println("All operations:")
        for (op in diff.allOperations) {
            println(" - $op")
        }
    }

}