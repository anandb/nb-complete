package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class PhpSourceParserTest {

    @Test
    void declaresClassesInterfacesTraitsEnumsAndFunctionsWithTheirNamespace() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App\\Services;

                class Billing {}
                interface Payable {}
                trait Loggable {}
                enum Status: string { case Active = 'active'; }
                function helper() {}
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("App\\Services\\Billing", PhpSourceParser.Kind.CLASS, 4),
                new PhpSourceParser.Declaration("App\\Services\\Payable", PhpSourceParser.Kind.INTERFACE, 5),
                new PhpSourceParser.Declaration("App\\Services\\Loggable", PhpSourceParser.Kind.TRAIT, 6),
                new PhpSourceParser.Declaration("App\\Services\\Status", PhpSourceParser.Kind.ENUM, 7),
                new PhpSourceParser.Declaration("App\\Services\\helper", PhpSourceParser.Kind.FUNCTION, 8)),
                declarations);
    }

    @Test
    void handlesBracedNamespacesAndSeveralNamespacesPerFile() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace First {
                    class A {}
                }
                namespace Second {
                    interface B {}
                }
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("First\\A", PhpSourceParser.Kind.CLASS, 3),
                new PhpSourceParser.Declaration("Second\\B", PhpSourceParser.Kind.INTERFACE, 6)),
                declarations);
    }

    @Test
    void ignoresMethodsButKeepsFunctionsDeclaredInABlock() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App;

                final class Service extends Base implements Port
                {
                    public function handle(): void {}
                    private static function make() {}
                }

                abstract class AbstractService {}

                if (!function_exists('boot')) {
                    function boot() {}
                }
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("App\\Service", PhpSourceParser.Kind.CLASS, 4),
                new PhpSourceParser.Declaration("App\\AbstractService", PhpSourceParser.Kind.CLASS, 10),
                new PhpSourceParser.Declaration("App\\boot", PhpSourceParser.Kind.FUNCTION, 13)),
                declarations);
    }

    @Test
    void ignoresMethodsOfAnAnonymousClass() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App;

                $listener = new class extends Base implements Port {
                    public function onEvent() {}
                };

                $other = new class(1) {
                    public function run() {}
                };

                function afterAnonymous() {}
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("App\\afterAnonymous", PhpSourceParser.Kind.FUNCTION, 12)),
                declarations);
    }

    @Test
    void ignoresDeclarationsInsideCommentsAndStrings() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                // class InLineComment {}
                # class InHashComment {}
                /* class InBlockComment {
                     function hidden() {}
                   } */
                $sql = 'class InSingleQuote {}';
                $html = "class InDoubleQuote {$x}";
                $template = <<<HTML
                class InHeredoc {}
                HTML;
                $raw = <<<'NOW'
                class InNowdoc {}
                NOW;
                class Real {}
                """);

        assertEquals(List.of(new PhpSourceParser.Declaration("Real", PhpSourceParser.Kind.CLASS, 15)),
                declarations);
    }

    @Test
    void ignoresImportsAndTraitUse() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App;

                use App\\Support\\{Helper, Str};
                use function App\\Support\\boot;
                use const App\\Support\\LIMIT;

                class UsesTraits {
                    use Loggable, Cacheable;
                }

                function real() {}
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("App\\UsesTraits", PhpSourceParser.Kind.CLASS, 8),
                new PhpSourceParser.Declaration("App\\real", PhpSourceParser.Kind.FUNCTION, 12)),
                declarations);
    }

    @Test
    void attributesDoNotHideTheDeclarationTheyDecorate() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App\\Http;

                #[Route('/home', methods: ['GET'])]
                #[Cache(ttl: 60)]
                class HomeController extends Controller
                {
                    #[Route('/index')]
                    public function index() {}
                }
                """);

        assertEquals(List.of(new PhpSourceParser.Declaration(
                "App\\Http\\HomeController", PhpSourceParser.Kind.CLASS, 6)), declarations);
    }

    @Test
    void classConstantsAndReferencesAreNotDeclarations() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App;

                $name = Billing::class;
                $other = [Billing::class => 1];
                if ($x instanceof Billing) { $y = 1; }
                function afterConstants() {}
                """);

        assertEquals(List.of(new PhpSourceParser.Declaration(
                "App\\afterConstants", PhpSourceParser.Kind.FUNCTION, 7)), declarations);
    }

    @Test
    void functionsByReferenceAndEmptyInputAreHandled() {
        assertEquals(List.of(new PhpSourceParser.Declaration(
                "App\\byRef", PhpSourceParser.Kind.FUNCTION, 3)),
                PhpSourceParser.parse("""
                        <?php
                        namespace App;
                        function &byRef(array &$items) { return $items; }
                        """));
        assertTrue(PhpSourceParser.parse(null).isEmpty());
        assertTrue(PhpSourceParser.parse("").isEmpty());
    }

    @Test
    void importsInsideABracedNamespaceDoNotLeakAsFunctions() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App {
                    use App\\Support\\{Helper, Str};
                    use function App\\Support\\boot;
                    class UsesHelper {}
                    function real() {}
                }
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("App\\UsesHelper", PhpSourceParser.Kind.CLASS, 5),
                new PhpSourceParser.Declaration("App\\real", PhpSourceParser.Kind.FUNCTION, 6)),
                declarations);
    }

    @Test
    void codeAfterAClosedBracedNamespaceIsGlobalAgain() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace Legacy {
                    class Old {}
                }
                class New {}
                function globalHelper() {}
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("Legacy\\Old", PhpSourceParser.Kind.CLASS, 3),
                new PhpSourceParser.Declaration("New", PhpSourceParser.Kind.CLASS, 5),
                new PhpSourceParser.Declaration("globalHelper", PhpSourceParser.Kind.FUNCTION, 6)),
                declarations);
    }

    @Test
    void aTruncatedImportDoesNotHideLaterDeclarations() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App;

                use App\\Support
                class Recovers {}

                function afterBrokenUse() {}
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("App\\Recovers", PhpSourceParser.Kind.CLASS, 5),
                new PhpSourceParser.Declaration("App\\afterBrokenUse", PhpSourceParser.Kind.FUNCTION, 7)),
                declarations);
    }

    @Test
    void aClosureUseListDoesNotSwallowLaterDeclarations() {
        List<PhpSourceParser.Declaration> declarations = PhpSourceParser.parse("""
                <?php
                namespace App;

                $mapper = function ($items) use ($tax): array {
                    function inner($item) { return $item; }
                    return $items;
                };
                class AfterClosure {}
                """);

        assertEquals(List.of(
                new PhpSourceParser.Declaration("App\\inner", PhpSourceParser.Kind.FUNCTION, 5),
                new PhpSourceParser.Declaration("App\\AfterClosure", PhpSourceParser.Kind.CLASS, 8)),
                declarations);
    }

    @Test
    void aPhpFileWithoutDeclarationsYieldsNothing() {
        assertTrue(PhpSourceParser.parse("""
                <?php
                echo "no declarations here";
                """).isEmpty());
    }
}
