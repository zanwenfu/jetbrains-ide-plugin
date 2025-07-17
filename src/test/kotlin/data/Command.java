package data;

public class Command {

    private String command;
    private String description;

    public Command(String command, String description) {
        this.command = command;
        this.description = description;
    }

    public String getCommand() {
        return command;
    }

    public String getDescription() {
        return description;
    }

    public void setCommand(String command) {
        this.command = command;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @Override
    public String toString() {
        return command + ": " + description;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }

        if (!(obj instanceof Command)) {
            return false;
        }

        Command other = (Command) obj;
        return command.equals(other.command) && description.equals(other.description);
    }

    @Override
    public int hashCode() {
        return command.hashCode() + description.hashCode();
    }

    public static void main(String[] args) {
        Command command = new Command("list", "List all tasks");
        System.out.println(command);
    }

}
