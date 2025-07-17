import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import javax.swing.ImageIcon
import javax.swing.JButton

class ButtonTest {

    @Test
    fun `test sonar button creation`() {
        val sonarButton = createSonarButton()

        // Ensure the button is not null
        assertNotNull(sonarButton, "Sonar button should not be null.")

        // Ensure the button's icon is set
        assertNotNull(sonarButton.icon, "Sonar button icon should not be null.")
        assertTrue(sonarButton.icon is ImageIcon, "Icon should be an instance of ImageIcon.")

        // Verify the icon is a valid image
        val imageIcon = sonarButton.icon as ImageIcon
        val bufferedImage = toBufferedImage(imageIcon.image)
        assertNotNull(bufferedImage, "BufferedImage conversion failed.")
        assertTrue(bufferedImage.width > 0 && bufferedImage.height > 0, "Icon dimensions should be valid.")
    }

    // Helper function to create the sonar button
    private fun createSonarButton(): JButton {
        val sonarButton = JButton()

        val iconPath = "icon/sonar_icon.png"
        val resource = this::class.java.classLoader.getResource(iconPath)
            ?: throw IllegalArgumentException("Icon resource not found: $iconPath")

        val imageIcon = ImageIcon(resource)
        sonarButton.icon = ImageIcon(imageIcon.image.getScaledInstance(24, 24, java.awt.Image.SCALE_SMOOTH))
        sonarButton.toolTipText = "Run SonarLint"

        return sonarButton
    }

    // Helper function to convert Image to BufferedImage
    private fun toBufferedImage(img: java.awt.Image): BufferedImage {
        if (img is BufferedImage) {
            return img
        }
        // Create a buffered image with transparency
        val bufferedImage = BufferedImage(img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_ARGB)

        // Draw the image on to the buffered image
        val g2 = bufferedImage.createGraphics()
        g2.drawImage(img, 0, 0, null)
        g2.dispose()

        return bufferedImage
    }
}
